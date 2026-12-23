package app.ygoscanner;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import app.ygoscanner.core.PriceBook;
import app.ygoscanner.databinding.ItemTotalBinding;

/** O alto da lista: quanto valem as cartas mostradas nela, de onde vêm os preços e o que falta buscar. */
final class TotalAdapter extends RecyclerView.Adapter<TotalAdapter.Holder> {
    static final class Holder extends RecyclerView.ViewHolder {
        final ItemTotalBinding ui;

        Holder(ItemTotalBinding ui) {
            super(ui.getRoot());
            this.ui = ui;
        }
    }

    /** Uma espera maior que esta, em minutos, vale o trabalho de pedir uma chave de acesso. */
    private static final int LONG_WAIT = 5;

    private final Runnable openSite;
    private PriceBook.Sum sum;
    private Prices.State state;
    private boolean shown;

    TotalAdapter(Runnable openSite) {
        this.openSite = openSite;
    }

    /** sum: das cartas mostradas. state: da busca, que é da coleção inteira; null se ela está desligada. */
    void show(PriceBook.Sum sum, Prices.State state) {
        this.sum = sum;
        this.state = state;
        boolean before = shown;
        shown = state != null && (sum.priced + sum.ranged + sum.lowest + sum.none > 0 || state.plan.missing + state.plan.old > 0);
        if (shown && before) notifyItemChanged(0, state);
        else if (shown) notifyItemInserted(0);
        else if (before) notifyItemRemoved(0);
    }

    @Override
    public int getItemCount() {
        return shown ? 1 : 0;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        Holder h = new Holder(ItemTotalBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        h.ui.source.setOnClickListener(v -> openSite.run());
        return h;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int i) {
        Context c = h.itemView.getContext();
        Ui.textOrGone(h.ui.sum, sum.priced == 0 ? "" : Ui.money(sum.cents));
        Ui.textOrGone(h.ui.source, source(c));
        Ui.textOrGone(h.ui.out, sum.priced > 0 ? out(c) : "");
        Ui.textOrGone(h.ui.progress, progress(c));
    }

    /** De quem são os preços à vista na lista: a API exige que isto esteja sempre escrito. */
    private CharSequence source(Context c) {
        if (sum.priced > 0) return Ui.sourced(c, c.getResources().getQuantityString(R.plurals.sum_source, sum.priced, sum.priced));
        if (sum.ranged + sum.lowest > 0) return Ui.sourced(c, c.getString(R.string.sum_ranges));
        return sum.none > 0 ? Ui.sourced(c, c.getString(R.string.no_offer) + " " + c.getString(R.string.source)) : "";
    }

    /** O que ficou fora da soma e não está sendo buscado. */
    private String out(Context c) {
        List<String> parts = new ArrayList<>();
        if (sum.none > 0) parts.add(c.getString(R.string.sum_none, sum.none));
        if (sum.lowest > 0) parts.add(c.getString(R.string.sum_lowest, sum.lowest));
        if (sum.open > 0) parts.add(c.getString(R.string.to_check, sum.open));
        return parts.isEmpty() ? "" : c.getString(R.string.sum_out, String.join(", ", parts));
    }

    /** O que falta buscar, e em quanto tempo; "" se nada. */
    private String progress(Context c) {
        if (state.plan.missing + state.plan.old == 0) return "";
        if (state.trouble != Prices.Trouble.NENHUM) return c.getString(state.trouble.all);
        int waiting = state.plan.sum.waiting, minutes = state.minutes(state.limit);
        String text = waiting == 0 ? c.getString(R.string.prices_updating)
                : c.getResources().getQuantityString(R.plurals.prices_missing, waiting, waiting);
        if (minutes > 1) text += " " + c.getString(R.string.prices_time, minutes);
        if (minutes > LONG_WAIT && state.limit < Myp.KEYED) text += " " + c.getString(R.string.prices_faster, state.minutes(Myp.KEYED));
        return text;
    }
}
