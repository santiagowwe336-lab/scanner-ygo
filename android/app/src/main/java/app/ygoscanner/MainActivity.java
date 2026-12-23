package app.ygoscanner;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.DecimalFormat;
import java.util.Collections;
import java.util.List;

import app.ygoscanner.core.Catalog;
import app.ygoscanner.core.Entry;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.Language;
import app.ygoscanner.core.PriceBook;
import app.ygoscanner.databinding.ActivityMainBinding;

/** Escanear: em cima, a câmera e o que o scanner está fazendo; embaixo, a última carta salva e o que falta dela. */
public final class MainActivity extends AppCompatActivity implements CameraSession.Listener {
    private static final String ASKED = "asked";
    /** Milissegundos até aceitar um toque numa pergunta nova: ela pode aparecer bem embaixo do dedo. */
    private static final long SETTLE = 350;

    private ActivityMainBinding ui;
    private CameraSession camera;
    private Feedback feedback;
    private Library library;
    /** O que está na tela; null até o scanner publicar a primeira vez. */
    private FrameAnalyzer.Snapshot shown;
    /** Como está a busca dos valores; null se ela está desligada. */
    private Prices.State prices;
    /** A pergunta que está na tela, e a que foi deixada para depois (ela continua em "A conferir"). */
    private EntryRules.Question question, later;
    private long questionSince, askedAt;
    private boolean asked;

    private final ActivityResultLauncher<String> askCamera =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), this::onPermission);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.edgeToEdge(this);
        ui = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(ui.getRoot());
        asked = state != null && state.getBoolean(ASKED);
        feedback = new Feedback(this);
        arrange();
        buttons();
        controls();
        FragmentManager fm = getSupportFragmentManager();
        fm.setFragmentResultListener(SearchSheet.RESULT, this, (k, b) -> pick(library.catalog.byId(b.getInt(SearchSheet.CARD))));
        fm.setFragmentResultListener(EditionSheet.RESULT, this, (k, b) -> update(Sheet.unpack(b)));
        fm.setFragmentResultListener(EditSheet.RESULT, this, (k, b) -> {
            Entry e = Sheet.unpack(b);
            if (b.getBoolean(EditSheet.DELETE)) library.analyzer.act((engine, now) -> engine.remove(e, now));
            else update(e);
        });
        App.get().loaded().observe(this, this::onLoaded);
        App.get().load();
    }

    /** A câmera vai até onde o painel começa. Ela não muda de tamanho quando ele cresce: ele passa por cima. */
    private void arrange() {
        int base = getResources().getDimensionPixelSize(R.dimen.panel_base), over = getResources().getDimensionPixelSize(R.dimen.panel_over);
        int row = ui.collection.getMinimumHeight(), top = ui.top.getPaddingTop();
        ViewCompat.setOnApplyWindowInsetsListener(ui.root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            ui.root.setPadding(bars.left, 0, bars.right, 0);
            ui.top.setPadding(ui.top.getPaddingLeft(), top + bars.top, ui.top.getPaddingRight(), ui.top.getPaddingBottom());
            ui.collection.setPadding(ui.collection.getPaddingLeft(), 0, ui.collection.getPaddingRight(), bars.bottom);
            ui.collection.setMinimumHeight(row + bars.bottom);
            ui.panel.setMinimumHeight(base + bars.bottom);
            ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) ui.cameraBox.getLayoutParams();
            if (p.bottomMargin != base + bars.bottom - over) {
                p.bottomMargin = base + bars.bottom - over;
                ui.cameraBox.setLayoutParams(p);
            }
            return insets;
        });
        View.OnLayoutChangeListener resized = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) v.post(this::fit);
        };
        ui.root.addOnLayoutChangeListener(resized);
        ui.top.addOnLayoutChangeListener(resized);
        ui.panel.addOnLayoutChangeListener(resized);
    }

    /**
     * Com muitas respostas o painel cresce, e o que não couber rola. Ele nunca cobre o aviso de dificuldade, e a
     * explicação de por que não há câmera fica no meio do que ele deixa livre.
     */
    private void fit() {
        int h = ui.root.getHeight(), top = ui.top.getBottom(), free = h - top - ui.actions.getHeight() - ui.collection.getHeight();
        ui.panelScroll.setMaxHeight(Math.max(h / 5, Math.min(h * 3 / 5, free)));
        int side = ui.blocked.getPaddingLeft();
        ui.blocked.setPadding(side, top, side, Math.max(0, ui.cameraBox.getBottom() - ui.panel.getTop()));
    }

    private void buttons() {
        ui.torch.setOnClickListener(v -> camera.setTorch(!camera.torchOn()));
        ui.zoom.setOnClickListener(v -> camera.nextZoom());
        ui.pause.setOnClickListener(v -> library.analyzer.act((engine, now) -> engine.paused = !engine.paused));
        ui.search.setOnClickListener(v -> search());
        ui.troubleAction.setOnClickListener(v -> {
            if (shown.reading) library.analyzer.act((engine, now) -> engine.skip(now));
            else search();
        });
        ui.settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        ui.collection.setOnClickListener(v -> startActivity(new Intent(this, CollectionActivity.class)));
        ui.edit.setOnClickListener(v -> edit());
        ui.last.setOnClickListener(v -> edit());
        ui.again.setOnClickListener(v -> library.analyzer.act((engine, now) -> engine.again(now)));
        ui.undo.setOnClickListener(v -> library.analyzer.act((engine, now) -> engine.undo(now)));
        ui.later.setOnClickListener(v -> {
            later = question;
            ask(null);
        });
        TooltipCompat.setTooltipText(ui.torch, getString(R.string.torch));
        TooltipCompat.setTooltipText(ui.settings, getString(R.string.settings));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(ASKED, asked);
    }

    // ------------------------------------------------------------------ base e câmera

    private void onLoaded(App.Loaded l) {
        library = l == null ? null : l.library;
        ui.tools.setVisibility(library == null ? View.INVISIBLE : View.VISIBLE);
        ui.panel.setVisibility(library == null ? View.INVISIBLE : View.VISIBLE);
        if (l == null) {
            ui.blocked.setVisibility(View.GONE);
            Ui.text(ui.status, getString(R.string.loading));
        } else if (library == null) {
            Ui.text(ui.status, "");
            block(getString(R.string.load_failed, l.error), R.string.retry, () -> App.get().load());
        } else {
            camera = new CameraSession(this, ui.preview, library.analyzer, this);
            focusOnTouch();
            controls();
            library.analyzer.snapshots().observe(this, this::show);
            library.prices.states().observe(this, s -> {
                prices = s;
                values();
            });
            resume();
            notices();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (library != null) resume();
    }

    private void resume() {
        // O leitor de texto pode ter falhado por falta de memória: a cada volta à tela, uma nova chance.
        library.analyzer.act((engine, now) -> engine.ocrOk = true);
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            if (blocked() && ui.blockedText.getText().equals(getString(R.string.camera_needed))) unblock();
            camera.start();
        } else if (asked) block(getString(R.string.camera_needed), R.string.allow_camera, this::askCamera);
        else {
            asked = true;
            askCamera.launch(Manifest.permission.CAMERA);
        }
    }

    private void askCamera() {
        askedAt = SystemClock.elapsedRealtime();
        askCamera.launch(Manifest.permission.CAMERA);
    }

    private void onPermission(boolean granted) {
        // Quem já recusou de vez não vê mais a pergunta do Android (a resposta é imediata): só pelas configurações.
        if (!granted && askedAt > 0 && SystemClock.elapsedRealtime() - askedAt < 400)
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
        askedAt = 0;
        if (library != null) resume();
    }

    /** Cobre a câmera com uma explicação e o botão que resolve. */
    private void block(String text, @StringRes int action, Runnable solve) {
        ui.blocked.setVisibility(View.VISIBLE);
        Ui.text(ui.blockedText, text);
        ui.blockedAction.setText(action);
        ui.blockedAction.setOnClickListener(v -> solve.run());
        controls();
        if (shown != null) show(shown);
    }

    private void unblock() {
        if (!blocked()) return;
        ui.blocked.setVisibility(View.GONE);
        controls();
        if (shown != null) show(shown);
    }

    private boolean blocked() {
        return ui.blocked.getVisibility() == View.VISIBLE;
    }

    @Override
    public void onCamera() {
        unblock();
        controls();
    }

    @Override
    public void onCameraError(String message) {
        block(message, R.string.retry, () -> camera.restart());
    }

    /** Lanterna, zoom e pausa. */
    private void controls() {
        boolean on = camera != null && !blocked(), torch = on && camera.torchOn();
        ui.torch.setEnabled(on && camera.hasTorch());
        ui.torch.setChecked(torch);
        ui.torch.setIconResource(torch ? R.drawable.ic_torch_on : R.drawable.ic_torch_off);
        ui.zoom.setEnabled(on && camera.hasZoom());
        String zoom = new DecimalFormat("0.#").format(on ? camera.zoom() : 1) + "×";
        Ui.text(ui.zoom, zoom);
        ui.zoom.setContentDescription(getString(R.string.zoom, zoom));
        ui.pause.setEnabled(on);
    }

    @SuppressLint("ClickableViewAccessibility") // é só para focar melhor; quem usa leitor de tela não perde nada
    private void focusOnTouch() {
        ui.preview.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_UP) {
                camera.focus(e.getX(), e.getY());
                ui.overlay.focusAt(e.getX(), e.getY());
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ ações

    private void search() {
        SearchSheet.show(getSupportFragmentManager(), shown == null ? Collections.emptyList() : shown.guesses);
    }

    private void pick(Catalog.Card c) {
        boolean camera = !blocked();
        library.analyzer.act((engine, now) -> {
            engine.paused = false;
            if (camera) engine.pick(c, now);
            else engine.add(c);
        });
    }

    private void edit() {
        if (shown != null && shown.last != null) EditSheet.show(getSupportFragmentManager(), shown.last);
    }

    private void update(Entry e) {
        library.analyzer.act((engine, now) -> library.store.update(e));
    }

    // ------------------------------------------------------------------ o que o scanner diz

    void show(FrameAnalyzer.Snapshot s) {
        if (shown != null && s.saves > shown.saves && s.last != null) feedback.saved(s.last.pending());
        shown = s;
        boolean on = !blocked();
        ui.root.setKeepScreenOn(on && s.awake);
        Ui.text(ui.status, on ? s.status : getString(R.string.no_camera));
        ui.trouble.setVisibility(on && !s.trouble.isEmpty() ? View.VISIBLE : View.GONE);
        if (!s.trouble.isEmpty()) {
            Ui.text(ui.troubleText, s.trouble);
            Ui.text(ui.troubleAction, getString(s.reading ? R.string.save_now : R.string.find));
        }
        ui.overlay.show(s.tone, s.outline);
        ui.pause.setIconResource(s.paused ? R.drawable.ic_play : R.drawable.ic_pause);
        String pause = getString(s.paused ? R.string.resume : R.string.pause);
        if (!pause.contentEquals(ui.pause.getContentDescription() == null ? "" : ui.pause.getContentDescription())) {
            ui.pause.setContentDescription(pause);
            TooltipCompat.setTooltipText(ui.pause, pause);
        }

        boolean wrong = !s.error.isEmpty();
        Ui.textOrGone(ui.message, wrong ? s.error : s.message);
        ui.message.setTextColor(getColor(wrong ? R.color.error : R.color.accent));
        ui.nothing.setVisibility(s.last == null ? View.VISIBLE : View.GONE);
        ui.last.setVisibility(s.last == null ? View.GONE : View.VISIBLE);
        if (s.last != null) last(s);
        // Dificuldade para ler a próxima carta: ela precisa aparecer inteira, e a pergunta sobre a anterior dá lugar.
        if (s.reading && !s.trouble.isEmpty()) later = s.question;
        ask(s.last == null || s.question == later ? null : s.question);
        ui.edit.setEnabled(s.last != null);
        ui.again.setEnabled(s.last != null);
        ui.undo.setEnabled(s.canUndo);
        Ui.text(ui.total, Ui.cards(this, s.size));
        Ui.textOrGone(ui.pending, s.pending == 0 ? "" : getString(R.string.to_check, s.pending));
        values();
    }

    /** O valor da última carta e o da coleção. Muda também quando chega um preço. */
    private void values() {
        PriceBook.Value v = prices == null || shown == null || shown.last == null ? null : library.prices.book.value(shown.last);
        Ui.textOrGone(ui.price, v == null ? "" : Ui.price(this, v, prices.trouble));
        boolean answered = v != null && v.when > 0;
        ui.price.setOnClickListener(!answered ? null : x -> Ui.open(this, v.link.isEmpty() ? Myp.SITE : v.link));
        ui.price.setClickable(answered); // sem isso, o toque não chegaria ao que está atrás: a carta, que abre em Editar
        boolean any = prices != null && prices.plan.sum.priced > 0;
        Ui.textOrGone(ui.worth, any ? Ui.money(prices.plan.sum.cents) + " " + getString(R.string.source) : "");
    }

    private void last(FrameAnalyzer.Snapshot s) {
        ui.photo.setImageBitmap(s.photo);
        ui.photo.setVisibility(s.photo == null ? View.GONE : View.VISIBLE);
        Catalog.Card card = library.rules.card(s.last);
        String local = card == null ? "" : card.nameIn(Language.ofLabel(s.last.language));
        ui.stripe.show(card);
        ui.stripe.setVisibility(s.photo == null ? View.VISIBLE : View.GONE); // na foto já se vê a moldura
        Ui.text(ui.name, Ui.name(this, s.last));
        Ui.textOrGone(ui.localName, local.equals(s.last.name) ? "" : local);
        Ui.text(ui.edition, Ui.edition(this, s.last));
        Ui.text(ui.details, Ui.details(this, s.last));
        Ui.textOrGone(ui.notes, String.join("\n", s.notes));
    }

    /** Mostra a pergunta em aberto sobre a última carta, com as respostas como botões. */
    private void ask(EntryRules.Question q) {
        if (q == question) return;
        question = q;
        questionSince = SystemClock.uptimeMillis();
        ui.ask.setVisibility(q == null ? View.GONE : View.VISIBLE);
        Ui.text(ui.question, q == null ? "" : q.text);
        ui.answers.removeAllViews(); // outra pergunta, outros botões, mesmo que os textos coincidam
        Ui.answers(ui.answers, q, e -> settled(() -> update(e)),
                () -> settled(() -> Ui.allAnswers(this, shown.last, q, this::update)));
        ui.panelScroll.scrollTo(0, 0);
    }

    private void settled(Runnable go) {
        if (SystemClock.uptimeMillis() - questionSince >= SETTLE) go.run();
    }

    // ------------------------------------------------------------------ avisos ao abrir

    private void notices() {
        if (library.setAside != null && !library.told) {
            new MaterialAlertDialogBuilder(this).setTitle(R.string.unreadable_title)
                    .setMessage(getString(R.string.unreadable, library.setAside))
                    .setPositiveButton(R.string.understood, (d, w) -> library.told = true).show();
            return;
        }
        // Depois de uma atualização da base: cartas salvas quando ela ainda não tinha todas as raridades da edição.
        if (library.baseDate.equals(App.get().prefs().getString(App.REVIEWED, ""))) return;
        App.run(this, () -> library.rules.toReview(library.store.entries(), library.revised), this::review, e -> {});
    }

    private void review(List<Entry> rows) {
        if (rows.isEmpty()) {
            reviewed();
            return;
        }
        new MaterialAlertDialogBuilder(this).setTitle(R.string.review_title)
                .setMessage(getResources().getQuantityString(R.plurals.review, rows.size(), rows.size()))
                .setCancelable(false)
                .setPositiveButton(R.string.review_mark, (d, w) -> {
                    library.analyzer.act((engine, now) -> library.store.update(rows));
                    reviewed();
                })
                .setNegativeButton(R.string.review_skip, (d, w) -> reviewed()).show();
    }

    private void reviewed() {
        App.get().prefs().edit().putString(App.REVIEWED, library.baseDate).apply();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        feedback.release();
    }
}
