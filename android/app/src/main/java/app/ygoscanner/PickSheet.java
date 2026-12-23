package app.ygoscanner;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.TextViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Collections;
import java.util.List;

import app.ygoscanner.core.Catalog;
import app.ygoscanner.databinding.ItemPickBinding;
import app.ygoscanner.databinding.SheetPickBinding;

/** Um campo de busca e uma lista que muda conforme se digita: para achar uma carta ou escolher a edição. */
public abstract class PickSheet extends Sheet {

    /** Um item da lista. */
    static final class Row {
        /** A carta, para a faixa de cor; null = sem faixa, e main é um código. */
        final Catalog.Card card;
        final CharSequence main, detail;
        final boolean current;
        final Runnable pick;

        Row(Catalog.Card card, CharSequence main, CharSequence detail, boolean current, Runnable pick) {
            this.card = card;
            this.main = main;
            this.detail = detail;
            this.current = current;
            this.pick = pick;
        }
    }

    SheetPickBinding ui;
    private final Adapter adapter = new Adapter();

    /** O texto digitado mudou (ou o painel abriu, com ele vazio). */
    abstract void typed(String text);

    @Override
    boolean tall() {
        return true;
    }

    @Override
    View create(LayoutInflater inflater, @Nullable Bundle state) {
        ui = SheetPickBinding.inflate(inflater);
        ui.list.setLayoutManager(new LinearLayoutManager(inflater.getContext()));
        ui.list.setAdapter(adapter);
        Ui.avoidBars(ui.list, Ui.BOTTOM);
        Ui.searchField(ui.field);
        return ui.getRoot();
    }

    @Override
    public void onViewStateRestored(@Nullable Bundle state) {
        super.onViewStateRestored(state);
        if (ui == null) return;
        ui.field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                typed(s.toString().trim());
            }
        });
        typed(ui.field.getText().toString().trim());
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        ui = null;
    }

    void show(List<Row> rows, CharSequence hint) {
        Ui.textOrGone(ui.hint, hint);
        adapter.rows = rows;
        adapter.notifyDataSetChanged();
        ui.list.scrollToPosition(0);
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final ItemPickBinding ui;

        Holder(ItemPickBinding ui) {
            super(ui.getRoot());
            this.ui = ui;
        }
    }

    private static final class Adapter extends RecyclerView.Adapter<Holder> {
        List<Row> rows = Collections.emptyList();

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Holder(ItemPickBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int i) {
            Row r = rows.get(i);
            h.ui.stripe.setVisibility(r.card == null ? View.GONE : View.VISIBLE);
            h.ui.stripe.show(r.card);
            TextViewCompat.setTextAppearance(h.ui.main, r.card == null ? R.style.Text_Code : R.style.Text_Name);
            h.ui.main.setText(r.main);
            Ui.textOrGone(h.ui.detail, r.detail);
            h.ui.current.setVisibility(r.current ? View.VISIBLE : View.GONE);
            h.itemView.setOnClickListener(v -> r.pick.run());
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }
}
