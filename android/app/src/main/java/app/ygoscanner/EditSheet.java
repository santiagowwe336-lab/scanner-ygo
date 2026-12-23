package app.ygoscanner;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.chip.ChipGroup;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import app.ygoscanner.core.Catalog;
import app.ygoscanner.core.Entry;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.Language;
import app.ygoscanner.core.PriceBook;
import app.ygoscanner.databinding.SheetEditBinding;

/**
 * Os quatro dados de uma carta, e quanto ela vale. Devolve {@link #RESULT} com a linha corrigida, ou com {@link #DELETE} se a
 * pessoa quer excluí-la.
 */
public final class EditSheet extends Sheet {
    static final String RESULT = "edit", DELETE = "delete";
    private static final String DRAFT = "draft";

    private SheetEditBinding ui;
    /** A carta com as correções feitas até agora: só vale ao salvar. */
    private Entry draft;

    static void show(FragmentManager fm, Entry e) {
        open(fm, new EditSheet(), pack(e));
    }

    @Override
    View create(LayoutInflater inflater, @Nullable Bundle state) {
        ui = SheetEditBinding.inflate(inflater);
        Bundle saved = state == null ? null : state.getBundle(DRAFT);
        draft = unpack(saved == null ? requireArguments() : saved);
        Ui.avoidBars(ui.buttons, Ui.BOTTOM);
        FragmentManager fm = getChildFragmentManager();
        fm.setFragmentResultListener(SearchSheet.RESULT, this, (k, b) ->
                change(library.rules.withCard(draft, library.catalog.byId(b.getInt(SearchSheet.CARD)))));
        fm.setFragmentResultListener(EditionSheet.RESULT, this, (k, b) -> change(unpack(b)));
        ui.changeCard.setOnClickListener(v -> SearchSheet.show(fm, Collections.emptyList()));
        ui.edition.setOnClickListener(v -> EditionSheet.show(fm, draft));
        ui.delete.setOnClickListener(v -> finish(true));
        ui.save.setOnClickListener(v -> finish(false));
        library.prices.states().observe(getViewLifecycleOwner(), s -> value());
        bind();
        return ui.getRoot();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (draft != null) out.putBundle(DRAFT, pack(draft));
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        ui = null;
        if (library != null) library.prices.editing(null);
    }

    private void finish(boolean delete) {
        Bundle b = pack(draft);
        b.putBoolean(DELETE, delete);
        getParentFragmentManager().setFragmentResult(RESULT, b);
        dismiss();
    }

    private void change(Entry e) {
        draft = e;
        bind();
    }

    private void bind() {
        EntryRules rules = library.rules;
        Catalog.Card card = rules.card(draft);
        Language language = Language.ofLabel(draft.language);
        EntryRules.Question q = rules.question(draft);
        ui.stripe.show(card);
        ui.name.setText(Ui.name(requireContext(), draft));
        String local = card == null ? "" : card.nameIn(language == null ? Language.PT : language);
        Ui.textOrGone(ui.localName, local.equals(draft.name) ? "" : local);
        answers(ui.names, q, EntryRules.Field.NOME, Entry.isChoice(draft.name));

        String code = draft.code();
        ui.code.setText(!code.isEmpty() ? code : draft.edition.isEmpty() ? getString(R.string.unknown_edition) : draft.edition);
        ui.setName.setText(Entry.isChoice(draft.edition) ? getString(R.string.original_or_reprint)
                : draft.edition.isEmpty() ? getString(R.string.choose_edition) : draft.setName());
        ui.setName.setVisibility(ui.setName.length() == 0 ? View.GONE : View.VISIBLE);
        ui.edition.setEnabled(card != null);
        ui.edition.setAlpha(card == null ? 0.5f : 1);
        answers(ui.sets, q, EntryRules.Field.EDICAO, Entry.isChoice(draft.edition));

        List<Language> languages = EntryRules.languages();
        List<String> labels = new ArrayList<>();
        for (Language l : languages) labels.add(l.label);
        Ui.chips(ui.languages, labels, languages.indexOf(language), i -> change(rules.withLanguage(draft, languages.get(i))));

        List<String> rarities = new ArrayList<>(rules.rarities(draft));
        boolean known = !rarities.isEmpty();
        for (String r : Entry.options(draft.rarity)) if (!rarities.contains(r)) rarities.add(0, r);
        int count = rarities.size();
        List<String> all = new ArrayList<>(rarities);
        all.add(getString(R.string.other_rarity));
        Ui.chips(ui.rarities, all, rarities.indexOf(draft.rarity), i -> {
            if (i < count) change(draft.withRarity(rarities.get(i)));
            else {
                List<String> every = rules.allRarities(draft);
                Ui.choose(requireActivity(), getString(R.string.rarity), every, n -> change(draft.withRarity(every.get(n))));
            }
        });
        Ui.textOrGone(ui.rarityHint, known || draft.code().isEmpty() ? "" : getString(R.string.no_rarity_known));
        library.prices.editing(draft);
        value();
    }

    /** O valor da carta, com as correções feitas até agora. */
    private void value() {
        ui.value.setVisibility(library.prices.on() ? View.VISIBLE : View.GONE);
        PriceBook.Value v = library.prices.book.value(draft);
        String amount = Ui.amount(requireContext(), v);
        Ui.textOrGone(ui.amount, v.kind == PriceBook.Value.Kind.SEM_ANUNCIO ? getString(R.string.no_offer) : amount);
        Ui.text(ui.why, why(v));
        ui.page.setVisibility(v.link.isEmpty() ? View.GONE : View.VISIBLE);
        ui.page.setOnClickListener(x -> Ui.open(requireActivity(), v.link));
    }

    /** De que anúncio é o valor, ou por que não há um. */
    private String why(PriceBook.Value v) {
        String day = new SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(new Date(v.when));
        Prices.State s = library.prices.states().getValue();
        switch (v.kind) {
            case INDEFINIDO: return getString(R.string.value_open);
            case POR_BUSCAR: return getString((s == null ? Prices.Trouble.NENHUM : s.trouble).one);
            case SEM_ANUNCIO: return getString(R.string.value_none, day);
            case FAIXA: return getString(R.string.value_range, day);
            default:
        }
        List<String> text = new ArrayList<>();
        if (!v.condition.isEmpty()) {
            text.add(getString(R.string.value_why, day, getString(R.string.only_used, v.condition)));
            text.add(getString(R.string.value_no_new));
        } else if (v.language == null) text.add(getString(R.string.value_why, day, getString(R.string.value_new)));
        else {
            text.add(getString(R.string.value_why, day, getString(R.string.value_new_language, v.language.label.toLowerCase(Locale.ROOT))));
            text.add(getString(R.string.value_no_language, draft.language.toLowerCase(Locale.ROOT)));
        }
        if (!v.rarity.isEmpty()) text.add(getString(R.string.value_rarity, v.rarity));
        return String.join(" ", text);
    }

    /** Os botões das respostas, quando a dúvida é entre poucas. */
    private void answers(ChipGroup g, EntryRules.Question q, EntryRules.Field field, boolean choice) {
        Ui.answers(g, choice && q != null && q.field == field ? q : null, this::change, () -> {});
    }
}
