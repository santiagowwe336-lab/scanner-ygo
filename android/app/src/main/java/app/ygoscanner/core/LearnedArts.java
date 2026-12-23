package app.ygoscanner.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import app.ygoscanner.core.Catalog.Card;

/**
 * Artes que este aparelho aprendeu: cartas cuja arte não está na base e que foram reconhecidas pelo
 * texto (ou indicadas pela pessoa). Um arquivo com uma linha por arte: id da carta e hash.
 */
public final class LearnedArts implements ScanEngine.Learner {
    private static final int MAX = 2000;

    private final File file;
    private final Catalog cat;
    private final ArtMatcher matcher;
    private int size;

    /** Lê o arquivo e passa as artes para o matcher. */
    public LearnedArts(File file, Catalog cat, ArtMatcher matcher) throws IOException {
        this.file = file;
        this.cat = cat;
        this.matcher = matcher;
        if (!file.exists()) return;
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        for (String line : lines) {
            String[] f = Catalog.split(line, '\t');
            if (f.length != 2 || f[1].length() != CardHasher.WORDS * 16) continue; // linha cortada
            try {
                Card c = cat.byId(Integer.parseInt(f[0]));
                long[] h = new long[CardHasher.WORDS];
                for (int i = 0; i < h.length; i++) h[i] = Long.parseUnsignedLong(f[1].substring(16 * i, 16 * i + 16), 16);
                if (c == null) continue; // saiu da base
                matcher.learn(c, h);
                size++;
            } catch (NumberFormatException e) {
                // linha estragada: ignora só ela
            }
        }
    }

    public synchronized int size() {
        return size;
    }

    @Override
    public synchronized void learn(Card card, long[] hash) {
        if (size >= MAX) return;
        matcher.learn(card, hash);
        size++;
        StringBuilder b = new StringBuilder().append(card.id).append('\t');
        for (long h : hash) b.append(String.format("%016x", h));
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write(b.append('\n').toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Sem gravar, a arte ainda vale enquanto o app estiver aberto.
        }
    }

    /** Esquece todas. Chamar na thread da análise. */
    public synchronized void clear() throws IOException {
        Files.deleteIfExists(file.toPath());
        matcher.forget();
        size = 0;
    }
}
