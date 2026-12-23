package app.ygoscanner;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentManager;

import java.util.ArrayList;
import java.util.List;

import app.ygoscanner.core.Catalog;
import app.ygoscanner.core.Language;
import app.ygoscanner.core.NameIndex;

/** Acha uma carta pelo nome. Devolve {@link #RESULT} com o id dela em {@link #CARD}. */
public final class SearchSheet extends PickSheet {
    static final String RESULT = "search", CARD = "card";
    private static final String GUESSES = "guesses";
    private static final int MAX = 40;

    private volatile int turn;

    /** guesses: cartas a sugerir enquanto nada foi digitado. */
    static void show(FragmentManager fm, List<Catalog.Card> guesses) {
        int[] ids = new int[guesses.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = guesses.get(i).id;
        Bundle args = new Bundle();
        args.putIntArray(GUESSES, ids);
        open(fm, new SearchSheet(), args);
    }

    @Override
    boolean keyboard() {
        return true;
    }

    @Override
    View create(LayoutInflater inflater, @Nullable Bundle state) {
        View v = super.create(inflater, state);
        ui.title.setText(R.string.which_card);
        ui.field.setImeOptions(ui.field.getImeOptions() | EditorInfo.IME_ACTION_SEARCH);
        ui.field.requestFocus();
        return v;
    }

    @Override
    void typed(String text) {
        int mine = ++turn;
        if (text.isEmpty()) {
            List<Row> rows = new ArrayList<>();
            for (int id : requireArguments().getIntArray(GUESSES)) {
                Catalog.Card c = library.catalog.byId(id);
                if (c != null) rows.add(row(c, c.nameIn(Language.PT)));
            }
            show(rows, getString(rows.isEmpty() ? R.string.card_help : R.string.card_guesses));
            return;
        }
        App.run(requireActivity(), () -> mine == turn ? library.names.search(text, MAX) : null, hits -> {
            if (hits == null || mine != turn || ui == null) return;
            List<Row> rows = new ArrayList<>();
            for (NameIndex.Hit h : hits)
                rows.add(row(h.card, h.oldName != null ? getString(R.string.old_name, h.oldName)
                        : h.card.nameIn(h.language == Language.EN ? Language.PT : h.language)));
            show(rows, rows.isEmpty() ? getString(R.string.no_card_found) : "");
        }, e -> {
            if (ui != null) show(new ArrayList<>(), getString(R.string.failed, Ui.reason(e)));
        });
    }

    /** other: o nome que casou com a busca, ou o em português. */
    private Row row(Catalog.Card c, String other) {
        return new Row(c, c.name, other.equals(c.name) ? "" : other, false, () -> {
            Bundle b = new Bundle();
            b.putInt(CARD, c.id);
            getParentFragmentManager().setFragmentResult(RESULT, b);
            dismiss();
        });
    }
}
