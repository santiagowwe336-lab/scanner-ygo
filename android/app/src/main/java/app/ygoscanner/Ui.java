package app.ygoscanner;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.TextAppearanceSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.inputmethod.EditorInfoCompat;
import androidx.core.widget.TextViewCompat;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import app.ygoscanner.core.Entry;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.PriceBook;

/** Pedaços de tela usados em mais de um lugar. */
final class Ui {
    /** Mais respostas que isto não ficam todas à vista: as outras abrem com "Ver todas". */
    private static final int ANSWERS = 8;

    private Ui() {}

    // ------------------------------------------------------------------ textos

    /** Troca o texto só se ele mudou: a câmera pede isso muitas vezes por segundo. */
    static void text(TextView v, CharSequence s) {
        if (!TextUtils.equals(v.getText(), s)) v.setText(s);
    }

    static void textOrGone(TextView v, CharSequence s) {
        text(v, s);
        v.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /** O que dizer de um erro. */
    static String reason(Throwable e) {
        String m = e.getLocalizedMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    private static void add(SpannableStringBuilder b, CharSequence text, Object span) {
        int from = b.length();
        b.append(text);
        b.setSpan(span, from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** Em laranja: o que falta conferir. */
    private static void open(SpannableStringBuilder b, Context c, CharSequence text) {
        add(b, text, new ForegroundColorSpan(c.getColor(R.color.warn)));
    }

    /** "1 carta", "212 cartas", "nenhuma carta" (pela regra do português, 0 iria no singular). */
    static String cards(Context c, int n) {
        return n == 0 ? c.getString(R.string.no_cards) : c.getResources().getQuantityString(R.plurals.cards, n, n);
    }

    /** "Common", "Common ou Rare", "Common, Rare ou Super Rare". */
    private static String either(List<String> options) {
        int last = options.size() - 1;
        return last <= 0 ? String.join("", options)
                : String.join(", ", options.subList(0, last)) + " ou " + options.get(last);
    }

    static CharSequence name(Context c, Entry e) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        if (e.name.isEmpty()) open(b, c, c.getString(R.string.unknown_card));
        else if (Entry.isChoice(e.name)) open(b, c, either(Entry.options(e.name)));
        else b.append(e.name);
        return b;
    }

    /** "SGX1-PTC05  Speed Duel GX: Duel Academy Box", com o código em destaque. */
    static CharSequence edition(Context c, Entry e) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        if (e.edition.isEmpty()) {
            open(b, c, c.getString(e.rarity.isEmpty() ? R.string.missing_edition_rarity : R.string.missing_edition));
            return b;
        }
        String code = e.code();
        if (code.isEmpty()) return e.edition;
        add(b, code, new TextAppearanceSpan(c, R.style.Text_Code));
        b.append("  ");
        if (Entry.isChoice(e.edition)) open(b, c, c.getString(R.string.original_or_reprint));
        else b.append(e.setName());
        return b;
    }

    /** "Português, Common". */
    static CharSequence details(Context c, Entry e) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        field(b, c, e.language, R.string.missing_language);
        if (e.edition.isEmpty() && e.rarity.isEmpty()) return b; // quem diz é a linha da edição
        b.append(", ");
        field(b, c, e.rarity, R.string.missing_rarity);
        return b;
    }

    private static void field(SpannableStringBuilder b, Context c, String value, @StringRes int missing) {
        if (value.isEmpty()) open(b, c, c.getString(missing));
        else if (Entry.isChoice(value)) {
            List<String> all = Entry.options(value);
            open(b, c, all.size() > 2 ? c.getString(R.string.rarity_options, all.size()) : either(all));
        } else b.append(value);
    }

    // ------------------------------------------------------------------ valor

    /** "R$ 1.234,56", que nunca é partido no meio. */
    static String money(long cents) {
        return "R$\u00A0" + PriceBook.reais(cents);
    }

    /** "R$ 4,00", "R$ 4,00 a R$ 120,00", "a partir de R$ 4,00"; "" se não há preço. */
    static String amount(Context c, PriceBook.Value v) {
        if (v.kind == PriceBook.Value.Kind.PRECO) return money(v.cents);
        if (v.kind != PriceBook.Value.Kind.FAIXA) return "";
        return v.high > v.cents ? c.getString(R.string.range, money(v.cents), money(v.high)) : c.getString(R.string.at_least, money(v.cents));
    }

    /**
     * No que o preço médio é diferente da carta: "média em inglês", "média de usada (SP)"; "" se em nada. Sem um
     * preço médio, o menor: "menor R$ 3,40 em inglês".
     */
    static String note(Context c, PriceBook.Value v) {
        if (v.kind == PriceBook.Value.Kind.FAIXA) return c.getString(R.string.lowest_range);
        String what = differences(c, v);
        if (v.kind == PriceBook.Value.Kind.MENOR) return (c.getString(R.string.lowest, money(v.cents)) + " " + what).trim();
        return what.isEmpty() ? "" : c.getString(R.string.only, what);
    }

    /** "de usada (SP), em inglês"; "" se nada. */
    private static String differences(Context c, PriceBook.Value v) {
        List<String> parts = new ArrayList<>();
        if (!v.condition.isEmpty()) parts.add(c.getString(R.string.only_used, v.condition));
        if (v.language != null) parts.add(c.getString(R.string.only_language, v.language.label.toLowerCase(Locale.ROOT)));
        if (!v.rarity.isEmpty()) parts.add(c.getString(R.string.only_rarity, v.rarity));
        return String.join(", ", parts);
    }

    /** Pinta "MYP Cards" como um link: tocar no texto leva para lá. */
    static SpannableStringBuilder sourced(Context c, String text) {
        SpannableStringBuilder b = new SpannableStringBuilder(text);
        int at = text.indexOf(Myp.NAME);
        if (at >= 0) b.setSpan(new ForegroundColorSpan(c.getColor(R.color.accent)), at, at + Myp.NAME.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    /** "R$ 12,50 no MYP Cards, em inglês", "Menor preço no MYP Cards: R$ 9,00", ou por que ainda não há um valor; "" se falta saber a edição. */
    static CharSequence price(Context c, PriceBook.Value v, Prices.Trouble trouble) {
        if (v.kind == PriceBook.Value.Kind.INDEFINIDO) return "";
        if (v.kind == PriceBook.Value.Kind.POR_BUSCAR) return c.getString(trouble.one);
        if (v.kind == PriceBook.Value.Kind.MENOR) return sourced(c, c.getString(R.string.price_lowest, money(v.cents)));
        String amount = amount(c, v), note = v.kind == PriceBook.Value.Kind.FAIXA ? "" : differences(c, v);
        SpannableStringBuilder b = sourced(c, (amount.isEmpty() ? c.getString(R.string.no_offer) : amount) + " " + c.getString(R.string.source)
                + (note.isEmpty() ? "" : ", " + note));
        b.setSpan(new TextAppearanceSpan(c, R.style.Text_Label), 0, amount.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    /** Abre a página no navegador. */
    static void open(Activity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(a, a.getString(R.string.no_browser, url), Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ a tela inteira

    /** Desenha atrás das barras do sistema, com ícones claros: o app é escuro mesmo com o celular no modo claro. */
    static void edgeToEdge(AppCompatActivity a) {
        EdgeToEdge.enable(a, SystemBarStyle.dark(0), SystemBarStyle.dark(0));
    }

    static final int SIDES = 1, TOP = 2, BOTTOM = 4;

    /** Afasta o conteúdo de v das barras do sistema (e, embaixo, do teclado) nesses lados. */
    static void avoidBars(View v, int edges) {
        boolean sides = (edges & SIDES) != 0, top = (edges & TOP) != 0, bottom = (edges & BOTTOM) != 0;
        int l = v.getPaddingLeft(), t = v.getPaddingTop(), r = v.getPaddingRight(), b = v.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(v, (x, insets) -> {
            Insets in = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.ime());
            x.setPadding(l + (sides ? in.left : 0), t + (top ? in.top : 0), r + (sides ? in.right : 0), b + (bottom ? in.bottom : 0));
            return insets;
        });
    }

    // ------------------------------------------------------------------ escolhas

    /**
     * Um botão por opção; checked = a atual, ou -1. Os botões só são refeitos se as opções mudaram, para não
     * tirar do lugar quem usa um leitor de tela.
     */
    static void chips(ChipGroup g, List<String> labels, int checked, IntConsumer pick) {
        boolean same = g.getChildCount() == labels.size();
        for (int i = 0; same && i < labels.size(); i++) same = TextUtils.equals(labels.get(i), ((Chip) g.getChildAt(i)).getText());
        if (!same) {
            g.removeAllViews();
            for (String s : labels) {
                Chip c = (Chip) LayoutInflater.from(g.getContext()).inflate(R.layout.chip, g, false);
                c.setText(s);
                g.addView(c);
            }
        }
        for (int i = 0; i < labels.size(); i++) {
            Chip c = (Chip) g.getChildAt(i);
            int n = i;
            c.setChecked(i == checked);
            c.setOnClickListener(v -> {
                c.setChecked(n == checked); // só fica marcada depois que a escolha vale
                pick.accept(n);
            });
        }
        g.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** As respostas de uma pergunta como botões (q null = nenhum). all: a pessoa quer ver a lista inteira. */
    static void answers(ChipGroup g, EntryRules.Question q, Consumer<Entry> answer, Runnable all) {
        int count = q == null ? 0 : q.options.size(), direct = count > ANSWERS ? ANSWERS - 1 : count;
        List<String> labels = new ArrayList<>();
        if (q != null) labels.addAll(q.options.subList(0, direct));
        if (direct < count) labels.add(g.getContext().getString(R.string.see_all, count));
        chips(g, labels, -1, i -> {
            if (i < direct) answer.accept(q.answers.get(i));
            else all.run();
        });
    }

    /** Uma lista para escolher um item. */
    static void choose(Activity a, CharSequence title, List<String> options, IntConsumer pick) {
        new MaterialAlertDialogBuilder(a).setTitle(title)
                .setItems(options.toArray(new String[0]), (d, i) -> pick.accept(i))
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Todas as respostas de uma pergunta que tem muitas. A edição tem uma tela própria, com busca. */
    static void allAnswers(AppCompatActivity a, Entry e, EntryRules.Question q, Consumer<Entry> answer) {
        if (q.field == EntryRules.Field.EDICAO) EditionSheet.show(a.getSupportFragmentManager(), e);
        else choose(a, q.text, q.options, i -> answer.accept(q.answers.get(i)));
    }

    /** O teclado não aprende o que é digitado numa busca. */
    static void searchField(EditText f) {
        f.setImeOptions(f.getImeOptions() | EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING);
        TextViewCompat.setCompoundDrawableTintList(f, f.getHintTextColors());
    }
}
