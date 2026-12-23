package app.ygoscanner.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Uma linha da coleção: nome, idioma, edição e raridade. Imutável: editar é trocar a linha por outra
 * com o mesmo id.
 *
 * Um campo vazio não foi identificado. Um campo com mais de uma resposta possível guarda todas:
 * "Common / Super Rare (escolha)". Nos dois casos a linha fica "a conferir".
 */
public final class Entry {
    private static final String CHOOSE = " (escolha)", OR = " / ";

    /** Só vale enquanto o app está aberto; não vai para a planilha. */
    public final long id;
    public final String name, language, edition, rarity;

    public Entry(long id, String name, String language, String edition, String rarity) {
        this.id = id;
        this.name = clean(name);
        this.language = clean(language);
        this.edition = clean(edition);
        this.rarity = clean(rarity);
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    public Entry withId(long v) {
        return new Entry(v, name, language, edition, rarity);
    }

    public Entry withName(String v) {
        return new Entry(id, v, language, edition, rarity);
    }

    public Entry withLanguage(String v) {
        return new Entry(id, name, v, edition, rarity);
    }

    public Entry withEdition(String v) {
        return new Entry(id, name, language, v, rarity);
    }

    public Entry withRarity(String v) {
        return new Entry(id, name, language, edition, v);
    }

    /** O código da edição: "LOB-EN001 (Legend of Blue Eyes White Dragon)" -> "LOB-EN001"; "" se não tem. */
    public String code() {
        int sp = edition.indexOf(' ');
        String first = sp < 0 ? edition : edition.substring(0, sp);
        return first.indexOf('-') > 0 ? first : "";
    }

    /** O nome da coleção: "LOB-EN001 (Legend of Blue Eyes White Dragon)" -> "Legend of Blue Eyes White Dragon". */
    public String setName() {
        String e = options(edition).isEmpty() ? "" : options(edition).get(0);
        int a = e.indexOf('('), b = e.lastIndexOf(')');
        return a >= 0 && b > a ? e.substring(a + 1, b) : "";
    }

    /** "LOB-EN001 (Legend of Blue Eyes White Dragon)", ou só o código se a coleção não é conhecida. */
    public static String edition(String code, String setName) {
        return setName == null || setName.isEmpty() ? code : code + " (" + setName + ")";
    }

    /** Falta algum dado ou há uma escolha por fazer. */
    public boolean pending() {
        return open(name) || open(language) || open(edition) || open(rarity);
    }

    /** O campo está vazio ou com uma escolha por fazer. */
    public static boolean open(String value) {
        return value.isEmpty() || isChoice(value);
    }

    public static boolean isChoice(String value) {
        return value.endsWith(CHOOSE);
    }

    /** As respostas possíveis de um campo: nenhuma se vazio, uma se decidido. */
    public static List<String> options(String value) {
        if (value.isEmpty()) return Collections.emptyList();
        if (!isChoice(value)) return Collections.singletonList(value);
        return Arrays.asList(value.substring(0, value.length() - CHOOSE.length()).split(OR));
    }

    /** O contrário de {@link #options}. */
    public static String choice(List<String> options) {
        if (options.isEmpty()) return "";
        return options.size() == 1 ? options.get(0) : String.join(OR, options) + CHOOSE;
    }

    /** Mesmos dados (o id não conta). */
    public boolean sameData(Entry o) {
        return o != null && name.equals(o.name) && language.equals(o.language) && edition.equals(o.edition)
                && rarity.equals(o.rarity);
    }

    @Override
    public String toString() {
        return name + " | " + language + " | " + edition + " | " + rarity;
    }
}
