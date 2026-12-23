package app.ygoscanner.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.ygoscanner.core.Catalog.Card;

/** Busca e ordem da lista da coleção. */
public final class EntryQuery {
    private EntryQuery() {}

    public enum Sort {RECENTES, ANTIGAS, NOME, EDICAO, VALOR}

    /**
     * As linhas (da mais antiga à mais nova) que têm todas as palavras de text, na ordem pedida. prices só é
     * usado para ordenar pelo valor.
     */
    public static List<Entry> run(List<Entry> rows, EntryRules rules, PriceBook prices, String text, boolean pendingOnly, Sort sort) {
        String[] words = words(text);
        List<Entry> out = new ArrayList<>();
        for (Entry e : rows) if ((!pendingOnly || e.pending()) && (words.length == 0 || has(all(e, rules), words))) out.add(e);
        if (sort == Sort.RECENTES || sort == Sort.VALOR) Collections.reverse(out); // no mesmo valor, a mais recente antes
        if (sort == Sort.NOME) out.sort((a, b) -> Fuzzy.words(a.name).compareTo(Fuzzy.words(b.name)));
        else if (sort == Sort.EDICAO) out.sort((a, b) -> order(a).compareTo(order(b)));
        else if (sort == Sort.VALOR) {
            Map<Long, Long> worth = new HashMap<>(); // um preço pode chegar no meio da ordenação
            for (Entry e : out) worth.put(e.id, prices.value(e).worth());
            out.sort((a, b) -> Long.compare(worth.get(b.id), worth.get(a.id)));
        }
        return out;
    }

    /** As que não têm código vão para o fim. */
    private static String order(Entry e) {
        String key = EntryRules.keyOf(e.code());
        return key == null ? "~" + e.name : key;
    }

    /** Tudo o que a linha diz, com o nome impresso no idioma dela. */
    private static String all(Entry e, EntryRules rules) {
        Card c = rules.card(e);
        String local = c == null ? "" : c.nameIn(Language.ofLabel(e.language));
        return Fuzzy.words(e.name + " " + local + " " + e.edition + " " + e.language + " " + e.rarity);
    }

    /** Palavras sem acento e em maiúsculas; "SGX1-PTC05" vira duas. */
    static String[] words(String text) {
        String w = Fuzzy.words(text == null ? "" : text);
        return w.isEmpty() ? new String[0] : Catalog.split(w, ' ');
    }

    static boolean has(String text, String[] words) {
        for (String w : words) if (!text.contains(w)) return false;
        return true;
    }
}
