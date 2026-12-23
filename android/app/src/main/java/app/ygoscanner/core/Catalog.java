package app.ygoscanner.core;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Base de cartas do TCG e hashes das artes, gerados no PC por build_index.py e export_android.py.
 * Imutável depois de carregada: pode ser lida de qualquer thread.
 */
public final class Catalog {

    /** Uma coleção (produto) com seu prefixo de código: LOB, "Legend of Blue Eyes White Dragon". */
    public static final class SetInfo {
        public final String prefix, name, date;
        /** Letras de idioma com que a coleção saiu, a preferida primeiro ("" = código sem letra). */
        public final String[] letters;

        SetInfo(String prefix, String name, String[] letters, String date) {
            this.prefix = prefix;
            this.name = name;
            this.letters = letters;
            this.date = date;
        }

        public boolean has(String l) {
            for (String x : letters) if (x.equals(l)) return true;
            return false;
        }

        /** Reimpressão de 25 anos: repete os códigos da coleção original, com outras raridades. */
        public boolean reprint() {
            return Catalog.reprint(name);
        }

        /** "2002", ou "" se a data não é conhecida. */
        public String year() {
            return date.length() >= 4 ? date.substring(0, 4) : "";
        }
    }

    static boolean reprint(String setName) {
        return setName.toLowerCase(Locale.ROOT).contains("25th anniversary edition");
    }

    /** Uma carta numa coleção: o número dela e todas as raridades em que saiu. */
    public static final class Edition {
        public final Card card;
        public final SetInfo set;
        public final String number;
        public final List<String> rarities;

        Edition(Card card, SetInfo set, String number, List<String> rarities) {
            this.card = card;
            this.set = set;
            this.number = number;
            this.rarities = rarities;
        }

        /** Prefixo e número, sem o idioma: LOB-EN001 e LOB-PT001 são a mesma edição. */
        public String key() {
            return set.prefix + "|" + number;
        }

        public String code(String letters) {
            return set.prefix + "-" + letters + number;
        }

        /** Código no idioma pedido, com as letras que a coleção usa para ele (LOB-PT001, LOB-E001...). */
        public String code(Language language) {
            for (String l : set.letters) if (Language.ofLetters(l) == language) return code(l);
            return code(language.modern());
        }

        public boolean in(Language language) {
            for (String l : set.letters) if (Language.ofLetters(l) == language) return true;
            return false;
        }
    }

    public static final class Card {
        /** Posição em {@link Catalog#cards}. */
        public final int index;
        public final int id;
        /** Nome em inglês, o que vai para a planilha. */
        public final String name;
        public final String frameType;
        /** Senhas impressas no canto da carta (pode ter mais de uma, por arte). */
        final int[] passcodes;
        private final String[] names; // por Language; "" = não conhecido
        /** Outros nomes em inglês: os impressos em edições antigas e os que versões anteriores da base usavam. */
        final String[] oldNames;
        public final List<Edition> editions = new ArrayList<>();

        Card(int index, int id, String name, String frameType, int[] passcodes, String[] names, String[] oldNames) {
            this.index = index;
            this.id = id;
            this.name = name;
            this.frameType = frameType;
            this.passcodes = passcodes;
            this.names = names;
            this.oldNames = oldNames;
        }

        /** Nome impresso na carta nesse idioma; o inglês se não é conhecido. */
        public String nameIn(Language l) {
            String n = l == null ? "" : names[l.ordinal()];
            return n.isEmpty() ? name : n;
        }

        /** Edições com esse prefixo e número: uma, ou duas quando há a reimpressão de 25 anos. */
        public List<Edition> editions(String key) {
            List<Edition> out = new ArrayList<>(2);
            for (Edition e : editions) if (e.key().equals(key)) out.add(e);
            return out;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public final List<Card> cards;
    /** Raridades conhecidas, das mais comuns às mais raras. */
    public final List<String> rarities;
    /** Hashes das artes: n x {@link CardHasher#WORDS} longs. */
    final long[] hashes;
    /** Para cada arte, a posição da carta em {@link #cards}. */
    final int[] artCard;
    public final int arts;
    private final Map<String, List<Card>> byName = new HashMap<>();
    private final Map<Integer, Card> byPasscode = new HashMap<>(), byId = new HashMap<>();
    private final Map<String, String> setNames = new HashMap<>();
    private final Map<String, List<Edition>> byCode = new HashMap<>();

    private Catalog(List<Card> cards, List<SetInfo> sets, List<String> rarities, long[] hashes, int[] artCard) {
        this.cards = Collections.unmodifiableList(cards);
        this.rarities = Collections.unmodifiableList(rarities);
        this.hashes = hashes;
        this.artCard = artCard;
        this.arts = artCard.length;
        for (SetInfo s : sets) if (!s.reprint()) setNames.putIfAbsent(s.prefix, s.name);
        for (Card c : cards) {
            byId.put(c.id, c);
            byName.computeIfAbsent(c.name.toLowerCase(Locale.ROOT), k -> new ArrayList<>(1)).add(c);
            for (int p : c.passcodes) byPasscode.put(p, c);
            for (Edition e : c.editions) byCode.computeIfAbsent(e.key(), k -> new ArrayList<>(1)).add(e);
        }
        Map<String, List<Card>> old = new HashMap<>();
        for (Card c : cards) for (String n : c.oldNames) old.computeIfAbsent(n.toLowerCase(Locale.ROOT), k -> new ArrayList<>(1)).add(c);
        old.forEach(byName::putIfAbsent); // só onde nenhuma carta se chama assim hoje
    }

    /** Cartas com esse nome em inglês, o de hoje ou um antigo (quase sempre uma só). */
    public List<Card> byName(String name) {
        List<Card> l = name == null ? null : byName.get(name.trim().toLowerCase(Locale.ROOT));
        return l == null ? Collections.emptyList() : l;
    }

    /** Carta com essa senha impressa, ou null. */
    public Card byPasscode(int passcode) {
        return byPasscode.get(passcode);
    }

    /** Carta com esse id, ou null. */
    public Card byId(int id) {
        return byId.get(id);
    }

    /** Nome da coleção com esse prefixo de código, ou "". */
    public String setName(String prefix) {
        String n = setNames.get(prefix);
        return n == null ? "" : n;
    }

    /** Edições com esse prefixo e número, de qualquer carta. */
    public List<Edition> byCode(String prefix, String number) {
        List<Edition> l = byCode.get(prefix + "|" + number);
        return l == null ? Collections.emptyList() : l;
    }

    // ------------------------------------------------------------------ leitura dos arquivos

    /**
     * sets.tsv: prefixo, nome, letras de idioma (vírgula; "-" = sem letra), data.
     * rarities.txt: uma raridade por linha, em ordem.
     * cards.tsv: id, nome, moldura, senhas, nomes em PT, ES, FR, DE e IT, outros nomes em inglês ("|"),
     *   edições ("coleção:número:raridade.raridade", separadas por ";", com as posições nos arquivos acima).
     * hashes.bin: "YGOH", versão, quantidade, bytes por hash; depois (posição da carta, hash).
     */
    public static Catalog load(InputStream setsTsv, InputStream raritiesTxt, InputStream cardsTsv, InputStream hashesBin)
            throws IOException {
        List<SetInfo> sets = new ArrayList<>(1500);
        for (String line : lines(setsTsv)) {
            String[] f = split(line, '\t');
            String[] letters = split(f[2], ',');
            for (int i = 0; i < letters.length; i++) letters[i] = letters[i].equals("-") ? "" : letters[i].intern();
            sets.add(new SetInfo(f[0].intern(), f[1], letters, f[3]));
        }
        List<String> rarities = lines(raritiesTxt);
        Map<String, List<String>> combos = new HashMap<>(); // as mesmas combinações se repetem em milhares de edições
        List<Card> cards = new ArrayList<>(16000);
        for (String line : lines(cardsTsv)) {
            String[] f = split(line, '\t');
            String[] codes = f[3].isEmpty() ? new String[0] : split(f[3], ',');
            int[] passcodes = new int[codes.length];
            for (int i = 0; i < codes.length; i++) passcodes[i] = Integer.parseInt(codes[i]);
            String[] names = new String[Language.values().length];
            names[Language.EN.ordinal()] = f[1];
            for (int i = 1; i < names.length; i++) names[i] = f[3 + i];
            String old = f[3 + names.length], eds = f[4 + names.length];
            Card c = new Card(cards.size(), Integer.parseInt(f[0]), f[1], f[2].intern(), passcodes, names,
                    old.isEmpty() ? NONE : split(old, '|'));
            for (String e : eds.isEmpty() ? new String[0] : split(eds, ';')) {
                String[] p = split(e, ':');
                List<String> rs = combos.get(p[2]);
                if (rs == null) {
                    rs = new ArrayList<>();
                    if (!p[2].isEmpty()) for (String r : split(p[2], '.')) rs.add(rarities.get(Integer.parseInt(r)));
                    rs = Collections.unmodifiableList(rs);
                    combos.put(p[2], rs);
                }
                c.editions.add(new Edition(c, sets.get(Integer.parseInt(p[0])), p[1], rs));
            }
            cards.add(c);
        }
        DataInputStream in = new DataInputStream(new BufferedInputStream(hashesBin, 1 << 16));
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (!Arrays.equals(magic, "YGOH".getBytes(StandardCharsets.US_ASCII))) throw new IOException("hashes.bin inválido");
        int version = in.readInt(), n = in.readInt(), bytes = in.readInt();
        if (version != 1 || bytes != CardHasher.WORDS * 8) throw new IOException("hashes.bin: formato " + version + "/" + bytes);
        byte[] raw = new byte[n * (4 + bytes)];
        in.readFully(raw);
        ByteBuffer b = ByteBuffer.wrap(raw);
        long[] hashes = new long[n * CardHasher.WORDS];
        int[] artCard = new int[n];
        for (int i = 0; i < n; i++) {
            artCard[i] = b.getInt();
            for (int w = 0; w < CardHasher.WORDS; w++) hashes[i * CardHasher.WORDS + w] = b.getLong();
        }
        return new Catalog(cards, sets, rarities, hashes, artCard);
    }

    private static final String[] NONE = {};

    private static List<String> lines(InputStream in) throws IOException {
        List<String> out = new ArrayList<>();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 16);
        for (String line; (line = r.readLine()) != null; ) if (!line.isEmpty() && line.charAt(0) != '#') out.add(line);
        return out;
    }

    /** Como String.split, sem expressão regular (são centenas de milhares de campos) e sem descartar vazios. */
    static String[] split(String s, char sep) {
        int n = 1;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == sep) n++;
        String[] out = new String[n];
        int start = 0, k = 0;
        for (int i = 0; i <= s.length(); i++)
            if (i == s.length() || s.charAt(i) == sep) {
                out[k++] = s.substring(start, i);
                start = i + 1;
            }
        return out;
    }
}
