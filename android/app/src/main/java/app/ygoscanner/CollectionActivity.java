package app.ygoscanner;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MenuItem;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.ygoscanner.core.CollectionStore;
import app.ygoscanner.core.Entry;
import app.ygoscanner.core.EntryQuery;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.Language;
import app.ygoscanner.core.PriceBook;
import app.ygoscanner.databinding.ActivityCollectionBinding;

/** A coleção: buscar, conferir o que falta, corrigir, excluir, ver quanto vale e levar a planilha para fora do celular. */
public final class CollectionActivity extends AppCompatActivity implements CollectionAdapter.Listener {
    private static final String CHOSEN = "chosen", SESSION = "session";
    /** Milissegundos para desfazer. */
    private static final int UNDO_TIME = 6000;

    private ActivityCollectionBinding ui;
    private Library library;
    private CollectionAdapter adapter;
    private TotalAdapter total;
    /** Como está a busca dos valores; null se ela está desligada. */
    private Prices.State prices;
    private EntryQuery.Sort sort;
    /** Seleção a refazer quando a base carregar (a tela foi recriada). */
    private long[] restored;
    /** O arquivo escolhido chegou antes de a base carregar (o Android tinha encerrado o app). */
    private Runnable whenLoaded;
    private volatile int turn;

    private final ActivityResultLauncher<String> pickTarget =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), uri -> withLibrary(uri, this::saveTo));
    private final ActivityResultLauncher<String[]> pickSource =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> withLibrary(uri, this::bringFrom));

    private final OnBackPressedCallback leaveSelection = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            adapter.choose(Collections.emptyList());
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.edgeToEdge(this);
        ui = ActivityCollectionBinding.inflate(getLayoutInflater());
        setContentView(ui.getRoot());
        Ui.avoidBars(ui.content, Ui.SIDES);
        Ui.avoidBars(ui.bar, Ui.TOP);
        Ui.avoidBars(ui.list, Ui.BOTTOM);
        Ui.searchField(ui.filter);
        ui.list.setLayoutManager(new LinearLayoutManager(this));
        sort = EntryQuery.Sort.values()[App.get().prefs().getInt(App.SORT, 0) % EntryQuery.Sort.values().length];
        if (state != null && state.getLong(SESSION) == App.get().session) restored = state.getLongArray(CHOSEN);
        getOnBackPressedDispatcher().addCallback(this, leaveSelection);
        ui.toolbar.setOnMenuItemClickListener(this::onMenu);
        ui.emptyAction.setOnClickListener(v -> finish());
        FragmentManager fm = getSupportFragmentManager();
        fm.setFragmentResultListener(EditionSheet.RESULT, this, (k, b) -> onAnswer(Sheet.unpack(b)));
        fm.setFragmentResultListener(EditSheet.RESULT, this, (k, b) -> {
            Entry e = Sheet.unpack(b);
            if (b.getBoolean(EditSheet.DELETE)) remove(Collections.singletonList(e.id));
            else change(Collections.singletonList(e));
        });
        toolbar();
        App.get().loaded().observe(this, this::onLoaded);
        App.get().load();
    }

    private void onLoaded(App.Loaded l) {
        library = l == null ? null : l.library;
        toolbar();
        if (library == null) {
            empty(l == null ? getString(R.string.loading) : getString(R.string.load_failed, l.error), false);
            return;
        }
        adapter = new CollectionAdapter(library.rules, library.prices, this);
        total = new TotalAdapter(() -> Ui.open(this, Myp.SITE));
        ui.list.setAdapter(new ConcatAdapter(total, adapter));
        ui.filter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                refresh(true);
            }
        });
        ui.show.setOnCheckedStateChangeListener((g, ids) -> refresh(true));
        if (restored != null) {
            List<Long> ids = new ArrayList<>();
            for (long id : restored) ids.add(id);
            adapter.choose(ids);
        }
        library.prices.states().observe(this, this::onPrices);
        refresh(false);
        if (whenLoaded != null) whenLoaded.run();
        whenLoaded = null;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong(SESSION, App.get().session);
        if (adapter == null) return;
        List<Long> ids = adapter.chosen();
        long[] a = new long[ids.size()];
        for (int i = 0; i < a.length; i++) a[i] = ids.get(i);
        out.putLongArray(CHOSEN, a);
    }

    private <T> void run(Callable<T> job, Consumer<T> done) {
        App.run(this, job, done, e -> {
            say(getString(R.string.failed, Ui.reason(e)));
            refresh(false);
        });
    }

    private void say(CharSequence text) {
        Snackbar.make(ui.root, text, Snackbar.LENGTH_LONG).show();
    }

    private String cards(int plural, int n) {
        return getResources().getQuantityString(plural, n, n);
    }

    // ------------------------------------------------------------------ a lista

    /** Uma lista pronta para mostrar. */
    private static final class Shown {
        final List<Entry> rows;
        final PriceBook.Sum sum;

        Shown(List<Entry> rows, PriceBook.Sum sum) {
            this.rows = rows;
            this.sum = sum;
        }
    }

    /** Refaz a lista. top: volta para o começo dela. */
    private void refresh(boolean top) {
        if (library == null) return;
        int mine = ++turn;
        String text = ui.filter.getText().toString().trim();
        boolean pending = ui.showPending.isChecked();
        EntryQuery.Sort by = sort();
        PriceBook book = library.prices.book;
        Prices.State before = prices;
        run(() -> {
            if (mine != turn) return null;
            List<Entry> rows = EntryQuery.run(library.store.entries(), library.rules, book, text, pending, by);
            return new Shown(rows, book.sum(rows));
        }, shown -> {
            if (shown == null || mine != turn) return;
            List<Entry> rows = shown.rows;
            showTotal(shown.sum);
            adapter.show(rows, pending, () -> {
                if (top) ui.list.scrollToPosition(0);
                if (prices != before) sumAgain(); // chegou um preço enquanto a lista era montada
            });
            int size = library.store.size();
            Ui.text(ui.showAll, getString(R.string.show_all, size));
            Ui.text(ui.showPending, getString(R.string.show_pending, library.store.pending()));
            if (!rows.isEmpty()) empty("", false);
            else if (size == 0) empty(getString(R.string.empty_collection), true);
            else if (text.isEmpty()) empty(getString(R.string.nothing_pending), false);
            else empty(getString(R.string.nothing_found, text), false);
        });
    }

    /** A ordem escolhida. Sem os valores, não há como ordenar por eles. */
    private EntryQuery.Sort sort() {
        return sort == EntryQuery.Sort.VALOR && !library.prices.on() ? EntryQuery.Sort.RECENTES : sort;
    }

    /** Chegou um preço, ou mudou o que falta buscar. */
    private void onPrices(Prices.State s) {
        boolean finished = prices != null && prices.plan.next != null && s != null && s.plan.next == null;
        prices = s;
        adapter.showValues();
        // Na ordem do valor, as cartas só trocam de lugar quando a busca termina, e não sob o dedo da pessoa.
        if (finished && sort() == EntryQuery.Sort.VALOR) refresh(false);
        else sumAgain();
    }

    /** Refaz só a soma das cartas mostradas. */
    private void sumAgain() {
        List<Entry> rows = adapter.getCurrentList();
        run(() -> library.prices.book.sum(rows), sum -> {
            if (rows == adapter.getCurrentList()) showTotal(sum); // senão, a lista nova traz a soma dela
        });
    }

    private void showTotal(PriceBook.Sum sum) {
        boolean atTop = !ui.list.canScrollVertically(-1);
        total.show(sum, prices);
        if (atTop) ui.list.scrollToPosition(0); // senão ele entraria acima do que está à vista
    }

    /** No lugar da lista, um recado; text vazio = mostra a lista. */
    private void empty(String text, boolean scan) {
        ui.empty.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        ui.list.setVisibility(text.isEmpty() ? View.VISIBLE : View.INVISIBLE);
        ui.emptyText.setText(text);
        ui.emptyAction.setVisibility(scan ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onOpen(Entry e) {
        EditSheet.show(getSupportFragmentManager(), e);
    }

    @Override
    public void onAnswer(Entry answer) {
        change(Collections.singletonList(answer));
    }

    @Override
    public void onAllAnswers(Entry e, EntryRules.Question q) {
        Ui.allAnswers(this, e, q, this::onAnswer);
    }

    // ------------------------------------------------------------------ mudanças, todas com volta

    /** Troca as linhas de mesmo id por estas. */
    private void change(List<Entry> after) {
        run(() -> {
            List<Entry> before = new ArrayList<>();
            for (Entry e : after) {
                Entry old = library.store.get(e.id);
                if (old != null && !old.sameData(e)) before.add(old);
            }
            library.store.update(after);
            return before;
        }, before -> {
            refresh(false);
            if (before.isEmpty()) return;
            String what = before.size() == 1 ? getString(R.string.changed_one, before.get(0).name) : cards(R.plurals.changed, before.size());
            undoable(what, () -> {
                library.store.update(before);
                return true;
            });
        });
    }

    private void remove(List<Long> ids) {
        run(() -> library.store.remove(ids), removed -> {
            refresh(false);
            undoable(cards(R.plurals.removed, removed.count()), () -> {
                library.store.restore(removed);
                return true;
            });
        });
    }

    private void undoable(String what, Callable<Boolean> undo) {
        Snackbar.make(ui.root, what, UNDO_TIME).setAction(R.string.undo, v -> run(undo, x -> refresh(false))).show();
    }

    // ------------------------------------------------------------------ seleção

    @Override
    public void onChosen() {
        toolbar();
    }

    /** A barra do alto: a da coleção, ou a da seleção enquanto houver uma. */
    private void toolbar() {
        int n = adapter == null ? 0 : adapter.chosen().size();
        boolean selecting = n > 0;
        if (selecting != leaveSelection.isEnabled() || ui.toolbar.getMenu().size() == 0) {
            leaveSelection.setEnabled(selecting);
            ui.toolbar.getMenu().clear();
            ui.toolbar.inflateMenu(selecting ? R.menu.selection : R.menu.collection);
            ui.toolbar.setNavigationIcon(selecting ? R.drawable.ic_close : R.drawable.ic_back);
            ui.toolbar.setNavigationContentDescription(selecting ? R.string.cancel : R.string.back);
            ui.toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
            ui.bar.setBackgroundColor(getColor(selecting ? R.color.panel_high : R.color.bg));
        }
        ui.toolbar.setTitle(selecting ? cards(R.plurals.cards, n) : getString(R.string.collection));
        if (selecting) return;
        ui.toolbar.getMenu().setGroupVisible(0, library != null);
        ui.toolbar.getMenu().findItem(R.id.update_values).setVisible(library != null && library.prices.on());
    }

    private void forChosen(UnaryOperator<Entry> edit) {
        List<Entry> after = new ArrayList<>();
        for (Entry e : chosenRows()) after.add(edit.apply(e));
        adapter.choose(Collections.emptyList());
        change(after);
    }

    private List<Entry> chosenRows() {
        List<Entry> out = new ArrayList<>();
        for (long id : adapter.chosen()) {
            Entry e = library.store.get(id);
            if (e != null) out.add(e);
        }
        return out;
    }

    private void chooseLanguage() {
        List<Language> all = EntryRules.languages();
        List<String> labels = new ArrayList<>();
        for (Language l : all) labels.add(l.label);
        Ui.choose(this, getString(R.string.language), labels, i -> forChosen(e -> library.rules.withLanguage(e, all.get(i))));
    }

    private void chooseRarity() {
        Set<String> likely = new LinkedHashSet<>(); // primeiro as que existem nas edições escolhidas
        for (Entry e : chosenRows()) likely.addAll(library.rules.rarities(e));
        likely.addAll(library.catalog.rarities);
        List<String> all = new ArrayList<>(likely);
        Ui.choose(this, getString(R.string.rarity), all, i -> forChosen(e -> e.withRarity(all.get(i))));
    }

    // ------------------------------------------------------------------ menu

    private boolean onMenu(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.share) checked(this::share);
        else if (id == R.id.sort) chooseSort();
        else if (id == R.id.update_values) run(library.prices::refresh, any -> {
            if (!any) say(getString(R.string.values_fresh));
        });
        else if (id == R.id.save_as) checked(() -> pickTarget.launch(getString(R.string.sheet_file)));
        else if (id == R.id.new_batch) newBatch();
        else if (id == R.id.copies) copies();
        else if (id == R.id.bring) pickSource.launch(new String[]{"*/*"}); // cada celular dá um tipo diferente ao CSV
        else if (id == R.id.set_language) chooseLanguage();
        else if (id == R.id.set_rarity) chooseRarity();
        else if (id == R.id.select_all) adapter.chooseAll();
        else if (id == R.id.remove) {
            List<Long> ids = adapter.chosen();
            adapter.choose(Collections.emptyList());
            remove(ids);
        } else return false;
        return true;
    }

    private void chooseSort() {
        List<String> names = new ArrayList<>(Arrays.asList(getString(R.string.sort_recent), getString(R.string.sort_oldest),
                getString(R.string.sort_name), getString(R.string.sort_edition))); // na ordem de EntryQuery.Sort
        if (library.prices.on()) names.add(getString(R.string.sort_value));
        new MaterialAlertDialogBuilder(this).setTitle(R.string.sort)
                .setSingleChoiceItems(names.toArray(new String[0]), sort().ordinal(), (d, i) -> {
                    sort = EntryQuery.Sort.values()[i];
                    App.get().prefs().edit().putInt(App.SORT, i).apply();
                    refresh(true);
                    d.dismiss();
                }).show();
    }

    // ------------------------------------------------------------------ planilha

    /** Antes de a planilha sair do celular, avisa se há dados a conferir ou valores por buscar. */
    private void checked(Runnable go) {
        int pending = library.store.pending(), waiting = prices == null ? 0 : prices.plan.sum.waiting;
        if (library.store.size() == 0) {
            say(getString(R.string.empty_collection));
            return;
        }
        if (pending + waiting == 0) {
            go.run();
            return;
        }
        List<String> text = new ArrayList<>();
        if (pending > 0) text.add(cards(R.plurals.pending_text, pending));
        if (waiting > 0) text.add(cards(R.plurals.waiting_text, waiting));
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this).setMessage(String.join("\n\n", text))
                .setTitle(pending > 0 ? R.string.pending_title : R.string.waiting_title)
                .setNegativeButton(R.string.pending_go, (d, w) -> go.run());
        if (pending == 0) b.setPositiveButton(R.string.waiting_wait, null).show();
        else b.setPositiveButton(R.string.pending_check, (d, w) -> {
            ui.filter.setText("");
            ui.showPending.setChecked(true);
        }).show();
    }

    private void share() {
        run(() -> {
            library.store.save(); // a planilha de uma versão anterior só é regravada na primeira mudança
            return library.store.csvFile();
        }, this::share);
    }

    private void share(File f) {
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.sheet_subject)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri("", uri));
        startActivity(Intent.createChooser(send, null));
    }

    private void withLibrary(Uri uri, Consumer<Uri> go) {
        if (uri == null) return; // a pessoa desistiu
        if (library != null) go.accept(uri);
        else whenLoaded = () -> go.accept(uri);
    }

    private void saveTo(Uri uri) {
        run(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException(getString(R.string.no_target));
                out.write(library.store.sheet());
            }
            return true;
        }, x -> say(getString(R.string.sheet_saved)));
    }

    private void bringFrom(Uri uri) {
        run(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException(getString(R.string.no_target));
                return library.rules.refreshed(CollectionStore.read(in));
            }
        }, rows -> {
            if (rows.isEmpty()) say(getString(R.string.bring_empty));
            else if (library.store.size() == 0) bring(rows, false);
            else new MaterialAlertDialogBuilder(this).setTitle(R.string.bring).setMessage(cards(R.plurals.bring_text, rows.size()))
                        .setPositiveButton(R.string.bring_add, (d, w) -> bring(rows, false))
                        .setNegativeButton(R.string.bring_replace, (d, w) -> bring(rows, true))
                        .setNeutralButton(R.string.cancel, null).show();
        });
    }

    private void bring(List<Entry> rows, boolean replace) {
        run(() -> {
            library.store.bring(rows, replace);
            return true;
        }, x -> {
            refresh(true);
            say(cards(R.plurals.brought, rows.size()));
        });
    }

    private void newBatch() {
        int size = library.store.size();
        if (size == 0) {
            say(getString(R.string.empty_collection));
            return;
        }
        new MaterialAlertDialogBuilder(this).setTitle(R.string.new_batch).setMessage(cards(R.plurals.new_batch_text, size))
                .setPositiveButton(R.string.new_batch_go, (d, w) -> run(library.store::archive, f -> refresh(true)))
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------------------ cópias guardadas

    private void copies() {
        run(() -> {
            List<File> files = library.store.copies();
            List<String> names = new ArrayList<>();
            for (File f : files) names.add(label(f));
            return Arrays.asList(files, names);
        }, both -> {
            @SuppressWarnings("unchecked") List<File> files = (List<File>) both.get(0);
            @SuppressWarnings("unchecked") List<String> names = (List<String>) both.get(1);
            if (files.isEmpty()) new MaterialAlertDialogBuilder(this).setTitle(R.string.copies).setMessage(R.string.no_copies)
                    .setPositiveButton(R.string.understood, null).show();
            else Ui.choose(this, getString(R.string.copies), names, i -> open(files.get(i), names.get(i)));
        });
    }

    /** "Leva de 23/12/2026 10:45 (120 cartas)" */
    private String label(File f) {
        Matcher m = Pattern.compile("(\\d{4})-(\\d\\d)-(\\d\\d)(?:_(\\d\\d)-(\\d\\d))?").matcher(f.getName());
        String when = !m.find() ? f.getName() : m.group(3) + "/" + m.group(2) + "/" + m.group(1)
                + (m.group(4) == null ? "" : " " + m.group(4) + ":" + m.group(5));
        String size;
        try {
            size = Ui.cards(this, CollectionStore.readFile(f).size());
        } catch (IOException e) {
            size = getString(R.string.copy_damaged);
        }
        return getString(f.getName().startsWith("leva") ? R.string.copy_batch : R.string.copy_day, when, size);
    }

    private void open(File f, String name) {
        List<String> actions = Arrays.asList(getString(R.string.share_sheet), getString(R.string.copy_add), getString(R.string.copy_replace));
        Ui.choose(this, name, actions, i -> {
            if (i == 0) share(f);
            else run(() -> library.rules.refreshed(CollectionStore.readFile(f)), rows -> bring(rows, i == 2));
        });
    }
}
