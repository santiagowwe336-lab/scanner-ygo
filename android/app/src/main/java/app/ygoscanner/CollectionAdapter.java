package app.ygoscanner;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.ygoscanner.core.Entry;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.PriceBook;
import app.ygoscanner.databinding.ItemCardBinding;

/** As cartas da coleção. Segurar uma começa a seleção; daí em diante cada toque seleciona ou solta. */
final class CollectionAdapter extends ListAdapter<Entry, CollectionAdapter.Holder> {
    interface Listener {
        void onOpen(Entry e);

        void onAnswer(Entry answer);

        void onAllAnswers(Entry e, EntryRules.Question q);

        /** Mudou quais cartas estão selecionadas. */
        void onChosen();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ItemCardBinding ui;

        Holder(ItemCardBinding ui) {
            super(ui.getRoot());
            this.ui = ui;
        }
    }

    private static final DiffUtil.ItemCallback<Entry> SAME = new DiffUtil.ItemCallback<Entry>() {
        @Override
        public boolean areItemsTheSame(@NonNull Entry a, @NonNull Entry b) {
            return a.id == b.id;
        }

        @Override
        public boolean areContentsTheSame(@NonNull Entry a, @NonNull Entry b) {
            return a.sameData(b);
        }
    };

    /** Só o valor das cartas mudou. */
    private static final Object VALUES = new Object();

    private final EntryRules rules;
    private final Prices prices;
    private final Listener listener;
    private final Set<Long> chosen = new LinkedHashSet<>();
    private boolean asking;

    CollectionAdapter(EntryRules rules, Prices prices, Listener listener) {
        super(SAME);
        this.rules = rules;
        this.prices = prices;
        this.listener = listener;
    }

    /** asking: mostra em cada carta as respostas do que falta nela. then roda com a lista já trocada. */
    void show(List<Entry> rows, boolean asking, Runnable then) {
        boolean changed = asking != this.asking;
        this.asking = asking;
        submitList(rows, () -> {
            if (changed) notifyItemRangeChanged(0, getItemCount(), SAME);
            if (then != null) then.run();
        });
    }

    /** Um preço chegou, ou a busca foi ligada ou desligada. */
    void showValues() {
        notifyItemRangeChanged(0, getItemCount(), VALUES);
    }

    // ------------------------------------------------------------------ seleção

    /** Ids das cartas selecionadas. */
    List<Long> chosen() {
        return new ArrayList<>(chosen);
    }

    /** Troca a seleção. */
    void choose(List<Long> ids) {
        chosen.clear();
        chosen.addAll(ids);
        notifyItemRangeChanged(0, getItemCount(), SAME);
        listener.onChosen();
    }

    void chooseAll() {
        List<Long> ids = new ArrayList<>();
        for (Entry e : getCurrentList()) ids.add(e.id);
        choose(ids);
    }

    private void toggle(Entry e) {
        boolean first = chosen.isEmpty();
        if (!chosen.remove(e.id)) chosen.add(e.id);
        // Com a seleção aberta, as respostas somem de todas as cartas: um toque passa a selecionar.
        if (asking && (first || chosen.isEmpty())) notifyItemRangeChanged(0, getItemCount(), SAME);
        else notifyItemChanged(getCurrentList().indexOf(e), SAME);
        listener.onChosen();
    }

    // ------------------------------------------------------------------ linhas

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        return new Holder(ItemCardBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int i, @NonNull List<Object> changes) {
        if (changes.size() == 1 && changes.get(0) == VALUES) value(h.ui, getItem(i));
        else onBindViewHolder(h, i);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int i) {
        Entry e = getItem(i);
        ItemCardBinding ui = h.ui;
        ui.stripe.show(rules.card(e));
        ui.name.setText(Ui.name(ui.name.getContext(), e));
        ui.edition.setText(Ui.edition(ui.name.getContext(), e));
        ui.details.setText(Ui.details(ui.name.getContext(), e));
        value(ui, e);
        boolean on = chosen.contains(e.id);
        ui.row.setActivated(on);
        ui.chosen.setVisibility(on ? View.VISIBLE : View.GONE);
        ui.row.setOnClickListener(v -> {
            if (chosen.isEmpty()) listener.onOpen(e);
            else toggle(e);
        });
        ui.row.setOnLongClickListener(v -> {
            toggle(e);
            return true;
        });
        EntryRules.Question q = asking && chosen.isEmpty() ? rules.question(e) : null;
        Ui.answers(ui.answers, q, listener::onAnswer, () -> listener.onAllAnswers(e, q));
    }

    private void value(ItemCardBinding ui, Entry e) {
        Context c = ui.name.getContext();
        PriceBook.Value v = prices.on() ? prices.book.value(e) : null;
        String amount = v == null ? "" : Ui.amount(c, v), missing = v == null ? ""
                : v.kind == PriceBook.Value.Kind.SEM_ANUNCIO ? c.getString(R.string.row_no_offer)
                : v.kind == PriceBook.Value.Kind.MENOR ? c.getString(R.string.row_no_average)
                : v.kind == PriceBook.Value.Kind.POR_BUSCAR ? c.getString(R.string.row_searching) : "";
        Ui.textOrGone(ui.price, amount.isEmpty() ? missing : amount);
        ui.price.setTextColor(c.getColor(amount.isEmpty() ? R.color.muted : R.color.text));
        Ui.textOrGone(ui.priceNote, v == null ? "" : Ui.note(c, v));
    }
}
