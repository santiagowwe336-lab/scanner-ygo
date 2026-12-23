package app.ygoscanner;

import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentManager;

import java.util.ArrayList;
import java.util.List;

import app.ygoscanner.core.Catalog;
import app.ygoscanner.core.Entry;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.Language;

/** Escolhe a edição de uma carta, na lista ou digitando o código. Devolve {@link #RESULT} com a linha corrigida. */
public final class EditionSheet extends PickSheet {
    static final String RESULT = "edition";

    private Entry entry;

    static void show(FragmentManager fm, Entry e) {
        open(fm, new EditionSheet(), pack(e));
    }

    @Override
    View create(LayoutInflater inflater, @Nullable Bundle state) {
        View v = super.create(inflater, state);
        entry = unpack(requireArguments());
        ui.title.setText(getString(R.string.which_edition, entry.name));
        ui.field.setHint(R.string.edition_hint);
        ui.field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        ui.field.setImeOptions(ui.field.getImeOptions() | EditorInfo.IME_ACTION_DONE);
        return v;
    }

    @Override
    void typed(String text) {
        EntryRules rules = library.rules;
        Language language = Language.ofLabel(entry.language);
        List<Catalog.Edition> now = rules.editions(entry);
        List<Row> rows = new ArrayList<>();
        for (Catalog.Edition x : rules.find(entry, text)) {
            String set = x.set.year().isEmpty() ? x.set.name : getString(R.string.set_year, x.set.name, x.set.year());
            String detail = x.rarities.isEmpty() ? set : set + "\n" + String.join(", ", x.rarities);
            rows.add(new Row(null, EntryRules.code(x, language), detail, now.size() == 1 && now.contains(x),
                    () -> pick(rules.withEdition(entry, x))));
        }
        String hint = text.isEmpty() ? getString(R.string.edition_help) : "";
        if (rows.isEmpty() && !text.isEmpty()) {
            EntryRules.Typed t = rules.withCode(entry, text);
            if (t.entry == null) hint = t.message;
            else if (t.message.isEmpty()) // um código desta carta, noutro idioma ou com letras antigas
                rows.add(new Row(null, t.entry.code(), t.entry.setName() + "\n" + t.entry.language, false, () -> pick(t.entry)));
            else {
                hint = t.message;
                if (t.swapped != null)
                    rows.add(new Row(t.other, t.other.name, getString(R.string.change_to_this, t.swapped.code()), false, () -> pick(t.swapped)));
                rows.add(new Row(null, t.entry.code(), getString(R.string.use_code), false, () -> pick(t.entry)));
            }
        }
        show(rows, hint);
    }

    private void pick(Entry e) {
        getParentFragmentManager().setFragmentResult(RESULT, pack(e));
        dismiss();
    }
}
