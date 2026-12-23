package app.ygoscanner.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A coleção: colecao.csv (separado por ';', UTF-8 com BOM: abre direto no Excel em português), com as
 * colunas nome, idioma, edicao e raridade e, se houver {@link #values}, valor_myp. Cada mudança é gravada na
 * hora, num arquivo temporário que só substitui o anterior depois de completo.
 *
 * Ao lado dela, backups/ guarda como a planilha estava no começo de cada dia de uso, e levas/ as
 * coleções encerradas com {@link #archive}.
 */
public final class CollectionStore {
    private static final List<String> COLUMNS = Arrays.asList("nome", "idioma", "edicao", "raridade");
    private static final String VALUE = "valor_myp";
    private static final int KEEP_BACKUPS = 15;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd"),
            MOMENT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    /** Linhas tiradas da coleção, com as posições, para poder desfazer. */
    public static final class Removed {
        private final TreeMap<Integer, Entry> at = new TreeMap<>();

        public int count() {
            return at.size();
        }
    }

    private final File dir, csv;
    private final Supplier<LocalDateTime> clock;
    private final List<Entry> rows = new ArrayList<>();
    /** Ids das cartas acrescentadas desde que o app abriu, na ordem. */
    private final List<Long> session = new ArrayList<>();
    private List<Entry> snapshot;
    private long nextId = 1, revision;
    private int pending;
    private String backedUp = "";
    /** O valor estimado de uma linha, como vai para a planilha; null = sem a coluna. Ao ler, ela é ignorada. */
    public volatile Function<Entry, String> values;
    /** Avisado a cada mudança nas linhas, na thread que mudou. */
    public volatile Runnable listener;

    public CollectionStore(File dir) throws IOException {
        this(dir, LocalDateTime::now);
    }

    CollectionStore(File dir, Supplier<LocalDateTime> clock) throws IOException {
        this.dir = dir;
        this.csv = new File(dir, "colecao.csv");
        this.clock = clock;
        if (csv.exists())
            try (InputStream in = new FileInputStream(csv)) {
                put(read(in));
            }
        changed();
    }

    public File csvFile() {
        return csv;
    }

    // ------------------------------------------------------------------ consulta

    /** As linhas, da mais antiga à mais nova. A mesma lista enquanto nada muda. */
    public synchronized List<Entry> entries() {
        if (snapshot == null) snapshot = Collections.unmodifiableList(new ArrayList<>(rows));
        return snapshot;
    }

    /** Muda a cada alteração: serve para saber se a tela precisa ser refeita. */
    public synchronized long revision() {
        return revision;
    }

    public synchronized int size() {
        return rows.size();
    }

    /** Quantas linhas têm algum dado a conferir. */
    public synchronized int pending() {
        return pending;
    }

    public synchronized Entry get(long id) {
        int i = indexOf(id);
        return i < 0 ? null : rows.get(i);
    }

    /** A última carta acrescentada desde que o app abriu (e ainda na coleção), ou null. */
    public synchronized Entry lastOfSession() {
        return session.isEmpty() ? null : get(session.get(session.size() - 1));
    }

    /** Ids das cartas acrescentadas desde que o app abriu. */
    public synchronized Set<Long> added() {
        return new HashSet<>(session);
    }

    private int indexOf(long id) {
        for (int i = rows.size() - 1; i >= 0; i--) if (rows.get(i).id == id) return i; // as mexidas costumam ser as últimas
        return -1;
    }

    // ------------------------------------------------------------------ mudanças

    private void changed() {
        snapshot = null;
        revision++;
        pending = 0;
        for (Entry e : rows) if (e.pending()) pending++;
        if (listener != null) listener.run();
    }

    private void put(List<Entry> add) {
        for (Entry e : add) rows.add(e.withId(nextId++));
    }

    /** Acrescenta uma carta; devolve a linha com o id. */
    public synchronized Entry add(Entry e) throws IOException {
        Entry row = e.withId(nextId++);
        rows.add(row);
        session.add(row.id);
        changed();
        save();
        return row;
    }

    /** Troca as linhas de mesmo id. */
    public synchronized void update(Collection<Entry> changes) throws IOException {
        boolean any = false;
        for (Entry e : changes) {
            int i = indexOf(e.id);
            if (i < 0 || rows.get(i).sameData(e)) continue;
            rows.set(i, e);
            any = true;
        }
        if (!any) return;
        changed();
        save();
    }

    public void update(Entry e) throws IOException {
        update(Collections.singletonList(e));
    }

    public synchronized Removed remove(Collection<Long> ids) throws IOException {
        Removed r = new Removed();
        Set<Long> gone = new HashSet<>(ids);
        for (int i = 0; i < rows.size(); i++) if (gone.contains(rows.get(i).id)) r.at.put(i, rows.get(i));
        if (r.count() == 0) return r;
        rows.removeAll(r.at.values());
        session.removeAll(gone);
        changed();
        save();
        return r;
    }

    /** Desfaz uma remoção: cada linha volta para o lugar em que estava. */
    public synchronized void restore(Removed r) throws IOException {
        for (Map.Entry<Integer, Entry> e : r.at.entrySet())
            if (indexOf(e.getValue().id) < 0) rows.add(Math.min(e.getKey(), rows.size()), e.getValue());
        changed();
        save();
    }

    /** Importa linhas: junta às atuais ou fica no lugar delas (que vão antes para levas/). */
    public synchronized void bring(List<Entry> add, boolean replace) throws IOException {
        if (replace && !rows.isEmpty()) archive();
        put(add);
        changed();
        save();
    }

    /** Encerra a leva: guarda a planilha em levas/ e começa outra vazia. Devolve o arquivo guardado. */
    public synchronized File archive() throws IOException {
        File to = new File(folder("levas"), "leva_" + clock.get().format(MOMENT) + ".csv");
        writeFile(to);
        rows.clear();
        session.clear();
        changed();
        save();
        return to;
    }

    // ------------------------------------------------------------------ cópias guardadas

    private File folder(String name) throws IOException {
        File f = new File(dir, name);
        if (!f.isDirectory() && !f.mkdirs() && !f.isDirectory()) throw new IOException("não consegui criar a pasta " + f);
        return f;
    }

    /** Levas encerradas e cópias diárias, da mais nova à mais antiga. */
    public List<File> copies() {
        List<File> out = new ArrayList<>();
        for (String name : new String[]{"levas", "backups"}) {
            File[] files = new File(dir, name).listFiles((d, n) -> n.endsWith(".csv"));
            if (files == null) continue;
            Arrays.sort(files, (a, b) -> b.getName().compareTo(a.getName()));
            out.addAll(Arrays.asList(files));
        }
        return out;
    }

    /** Antes da primeira gravação do dia, guarda como a planilha estava. */
    private void backup() throws IOException {
        String day = clock.get().format(DAY);
        if (day.equals(backedUp)) return;
        backedUp = day;
        File to = new File(new File(dir, "backups"), "colecao_" + day + ".csv");
        if (!csv.exists() || csv.length() < 100 || to.exists()) return; // vazia, ou já guardada hoje
        folder("backups");
        Files.copy(csv.toPath(), to.toPath());
        File[] all = to.getParentFile().listFiles((d, n) -> n.endsWith(".csv"));
        if (all == null) return;
        Arrays.sort(all, (a, b) -> b.getName().compareTo(a.getName()));
        for (int i = KEEP_BACKUPS; i < all.length; i++) Files.deleteIfExists(all[i].toPath());
    }

    // ------------------------------------------------------------------ planilha

    public synchronized void save() throws IOException {
        try {
            backup();
        } catch (IOException e) {
            // Sem a cópia do dia (por exemplo, sem espaço) a coleção ainda deve ser gravada.
            backedUp = "";
        }
        writeFile(csv);
    }

    private void writeFile(File to) throws IOException {
        File tmp = new File(to.getParentFile(), to.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(sheet());
            out.getFD().sync(); // no disco antes de substituir o arquivo anterior
        }
        Files.move(tmp.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** A planilha inteira. */
    public synchronized byte[] sheet() {
        Function<Entry, String> values = this.values;
        StringBuilder b = new StringBuilder(64 * (rows.size() + 1));
        b.append('\uFEFF');
        List<String> head = new ArrayList<>(COLUMNS);
        if (values != null) head.add(VALUE);
        writeRow(b, head);
        for (Entry e : rows) {
            List<String> row = new ArrayList<>(Arrays.asList(e.name, e.language, e.edition, e.rarity));
            if (values != null) row.add(values.apply(e));
            writeRow(b, row);
        }
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void writeRow(StringBuilder b, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) b.append(';');
            String s = values.get(i);
            if (s.indexOf(';') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0)
                b.append('"').append(s.replace("\"", "\"\"")).append('"');
            else b.append(s);
        }
        b.append("\r\n");
    }

    /**
     * Lê uma planilha deste app, de qualquer versão, ou uma regravada pelo Excel (que pode trocar o
     * separador e a codificação). As colunas são achadas pelo nome.
     */
    public static List<Entry> read(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0; ) bo.write(buf, 0, n);
        String text = decode(bo.toByteArray());
        int eol = text.indexOf('\n');
        String first = eol < 0 ? text : text.substring(0, eol);
        char sep = first.indexOf(';') >= 0 ? ';' : first.indexOf('\t') >= 0 ? '\t' : ',';
        List<List<String>> table = parse(text, sep);
        List<Entry> out = new ArrayList<>();
        if (table.isEmpty()) return out;
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < table.get(0).size(); i++) col.put(table.get(0).get(i).trim().toLowerCase(Locale.ROOT), i);
        if (!col.containsKey("nome")) throw new IOException("a planilha não tem a coluna \"nome\"");
        for (List<String> r : table.subList(1, table.size())) {
            String edition = get(r, col, "edicao"), rarity = get(r, col, "raridade");
            // Versão 1.2: o código ficava numa coluna separada.
            if (col.containsKey("codigo_edicao")) {
                String code = get(r, col, "codigo_edicao");
                if (!code.isEmpty()) edition = Entry.edition(code, edition);
            }
            Entry e = new Entry(0, get(r, col, "nome"), get(r, col, "idioma"), edition, official(rarity));
            if (!(e.name + e.edition).isEmpty()) out.add(e);
        }
        return out;
    }

    /**
     * Até a versão 1.3 a base tinha raridades com nome fora do padrão (uma "Short Print" é uma Common de
     * tiragem menor) e até textos que não são raridade. A base de hoje já sai limpa de rarities.py.
     */
    private static final Map<String, String> OLD_RARITIES = new HashMap<>();

    static {
        for (String s : new String[]{"Short Print", "Super Short Print", "SP", "SSP"}) OLD_RARITIES.put(s, "Common");
        OLD_RARITIES.put("PLatinum Secret Rare", "Platinum Secret Rare");
        OLD_RARITIES.put("Extra Secret", "Extra Secret Rare");
        OLD_RARITIES.put("Starfoil", "Starfoil Rare");
        OLD_RARITIES.put("Cr", "Collector's Rare");
        for (String s : new String[]{"2", "3", "?", "New", "New artwork", "Reprint", "European debut", "Oceanian debut",
                "European & Oceanian debut", "force-SMW"}) OLD_RARITIES.put(s, "");
    }

    /** A raridade (ou a escolha) com os nomes de hoje. */
    private static String official(String rarity) {
        List<String> out = new ArrayList<>();
        boolean dropped = false;
        for (String r : Entry.options(rarity.replace(" (confirmar)", " (escolha)"))) { // "(confirmar)": versão 1.2
            String name = OLD_RARITIES.getOrDefault(r, r);
            dropped |= name.isEmpty();
            if (!name.isEmpty() && !out.contains(name)) out.add(name);
        }
        return dropped && out.size() == 1 ? "" : Entry.choice(out); // a que sobrou não foi a pessoa que escolheu
    }

    private static String get(List<String> row, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        return i == null || i >= row.size() ? "" : row.get(i).trim();
    }

    private static String decode(byte[] data) {
        String s = new String(data, StandardCharsets.UTF_8);
        if (s.indexOf('\uFFFD') >= 0) s = new String(data, Charset.forName("windows-1252"));
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    static List<List<String>> parse(String text, char sep) {
        List<List<String>> out = new ArrayList<>();
        List<String> rec = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c != '"') f.append(c);
                else if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    f.append('"');
                    i++;
                } else quoted = false;
            } else if (c == '"') quoted = true;
            else if (c == sep) {
                rec.add(f.toString());
                f.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                rec.add(f.toString());
                f.setLength(0);
                out.add(rec);
                rec = new ArrayList<>();
            } else f.append(c);
        }
        if (f.length() > 0 || !rec.isEmpty()) {
            rec.add(f.toString());
            out.add(rec);
        }
        return out;
    }

    /** Uma cópia guardada (de {@link #copies}). */
    public static List<Entry> readFile(File f) throws IOException {
        return read(new ByteArrayInputStream(Files.readAllBytes(f.toPath())));
    }
}
