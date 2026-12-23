package app.ygoscanner.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.IntFunction;

import app.ygoscanner.core.Catalog.Card;

/**
 * Reconhece a carta pela arte: hash do recorte da arte comparado com o índice inteiro.
 * Testa a carta em pé e de cabeça para baixo, a caixa de arte normal e a de Pêndulo,
 * e pequenos deslocamentos (a carta nunca fica exatamente na moldura).
 */
public final class ArtMatcher {
    public static final int N_BITS = CardHasher.WORDS * 64;
    // Caixas da arte em 421x614 (iguais às do ygo_common.py, que gerou o índice).
    static final int[][] ART_BOXES = {{50, 111, 371, 432}, {28, 108, 393, 382}};
    private static final int STEP = 8, FINE = 4;
    /** Diferença (em bits) já claramente certa: não precisa testar outros recortes nem deslocar. */
    private static final int EARLY = (int) (0.15 * N_BITS);
    /** Folga na passada rápida abaixo da qual a 2ª melhor combinação também é refinada. */
    private static final int CLOSE = (int) (0.06 * N_BITS);
    /** Quantas cartas o resultado traz. */
    static final int RANK = 8;

    /** Uma carta e a diferença da arte mais parecida dela: 0 = igual, ~0,5 = sem relação. */
    public static final class Near {
        public final Card card;
        public final float dist;

        Near(Card card, float dist) {
            this.card = card;
            this.dist = dist;
        }
    }

    public static final class Match {
        /** As cartas de arte mais parecida, da mais à menos. */
        public final List<Near> ranking;
        /** A carta estava de cabeça para baixo. */
        public final boolean rotated;
        /** Casou pela janela da arte de Pêndulo: nessas cartas o código fica embaixo, à esquerda. */
        public final boolean pendulum;
        /** Qual dos recortes candidatos casou melhor, e ele em cinza 421x614 (como veio, sem girar). */
        public final int candidate;
        public final int[] image;
        /** Hash da arte desse recorte. */
        final long[] hash;

        Match(List<Near> ranking, boolean rotated, boolean pendulum, int candidate, int[] image, long[] hash) {
            this.ranking = ranking;
            this.rotated = rotated;
            this.pendulum = pendulum;
            this.candidate = candidate;
            this.image = image;
            this.hash = hash;
        }

        public float dist() {
            return ranking.get(0).dist;
        }
    }

    private final Catalog cat;
    // Artes da base e, depois delas, as aprendidas neste aparelho.
    private long[] hashes;
    private int[] owner;
    private int arts;
    private final short[] nearest; // por carta, na última comparação

    public ArtMatcher(Catalog cat) {
        this.cat = cat;
        nearest = new short[cat.cards.size()];
        forget();
    }

    /** Volta a usar só as artes da base. */
    void forget() {
        hashes = cat.hashes;
        owner = cat.artCard;
        arts = cat.arts;
    }

    /** Acrescenta uma arte desta carta (vale para os próximos quadros). */
    void learn(Card card, long[] hash) {
        if (arts == owner.length) {
            owner = Arrays.copyOf(owner, arts + 64);
            hashes = Arrays.copyOf(hashes, owner.length * CardHasher.WORDS);
        }
        owner[arts] = card.index;
        System.arraycopy(hash, 0, hashes, arts * CardHasher.WORDS, CardHasher.WORDS);
        arts++;
    }

    private static int bits(long[] h, int o, long[] q) {
        return Long.bitCount(h[o] ^ q[0]) + Long.bitCount(h[o + 1] ^ q[1]) + Long.bitCount(h[o + 2] ^ q[2])
                + Long.bitCount(h[o + 3] ^ q[3]) + Long.bitCount(h[o + 4] ^ q[4]) + Long.bitCount(h[o + 5] ^ q[5])
                + Long.bitCount(h[o + 6] ^ q[6]) + Long.bitCount(h[o + 7] ^ q[7]);
    }

    private int bestDistance(long[] q) {
        long[] h = hashes;
        int best = Integer.MAX_VALUE;
        for (int i = 0, o = 0; i < arts; i++, o += CardHasher.WORDS) best = Math.min(best, bits(h, o, q));
        return best;
    }

    private List<Near> rank(long[] q) {
        Arrays.fill(nearest, Short.MAX_VALUE);
        for (int i = 0, o = 0; i < arts; i++, o += CardHasher.WORDS) {
            short d = (short) bits(hashes, o, q);
            if (d < nearest[owner[i]]) nearest[owner[i]] = d;
        }
        int[] top = new int[Math.min(RANK, nearest.length)];
        int n = 0;
        for (int c = 0; c < nearest.length; c++) {
            if (nearest[c] == Short.MAX_VALUE || (n == top.length && nearest[c] >= nearest[top[n - 1]])) continue;
            int at = n < top.length ? n++ : n - 1;
            for (; at > 0 && nearest[top[at - 1]] > nearest[c]; at--) top[at] = top[at - 1];
            top[at] = c;
        }
        List<Near> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(new Near(cat.cards.get(top[i]), nearest[top[i]] / (float) N_BITS));
        return Collections.unmodifiableList(out);
    }

    private static long[] hashAt(int[] card, int[] box, int dx, int dy) {
        int x0 = CardLocator.clamp(box[0] + dx, 0, CardLocator.CARD_W - 2);
        int y0 = CardLocator.clamp(box[1] + dy, 0, CardLocator.CARD_H - 2);
        int x1 = CardLocator.clamp(box[2] + dx, x0 + 1, CardLocator.CARD_W);
        int y1 = CardLocator.clamp(box[3] + dy, y0 + 1, CardLocator.CARD_H);
        return CardHasher.hash(card, CardLocator.CARD_W, x0, y0, x1 - x0, y1 - y0);
    }

    /** Uma combinação de recorte, rotação e caixa da arte, com o hash e a menor diferença para o índice. */
    private static final class Try {
        final int candidate, rot, box;
        int dist;
        long[] hash;

        Try(int candidate, int rot, int box, int dist, long[] hash) {
            this.candidate = candidate;
            this.rot = rot;
            this.box = box;
            this.dist = dist;
            this.hash = hash;
        }
    }

    /**
     * candidate.apply(0..count-1): recortes da carta em cinza 421x614, do mais provável ao menos
     * (hipóteses do CardLocator e a própria moldura), gerados só se for preciso. Passada rápida em cada
     * um, parando quando um já casa bem; depois pequenos deslocamentos só no melhor.
     */
    public Match identify(int count, IntFunction<int[]> candidate) {
        Try first = null, second = null;
        int[][][] imgs = new int[count][][];
        for (int c = 0; c < count && (first == null || first.dist > EARLY); c++) {
            int[] img = candidate.apply(c);
            imgs[c] = new int[][]{img, CardLocator.rotate180(img)};
            for (int rot = 0; rot < 2; rot++)
                for (int b = 0; b < ART_BOXES.length; b++) {
                    long[] q = hashAt(imgs[c][rot], ART_BOXES[b], 0, 0);
                    Try t = new Try(c, rot, b, bestDistance(q), q);
                    if (first == null || t.dist < first.dist) {
                        second = first;
                        first = t;
                    } else if (second == null || t.dist < second.dist) second = t;
                }
        }
        if (first.dist > EARLY) {
            shift(first, imgs);
            // A passada rápida erra por pouco: a 2ª melhor também ganha uma chance se ficou perto.
            if (first.dist > EARLY && second.dist - first.dist <= CLOSE) {
                shift(second, imgs);
                if (second.dist < first.dist) first = second;
            }
        }
        return new Match(rank(first.hash), first.rot == 1, first.box == 1, first.candidate, imgs[first.candidate][0], first.hash);
    }

    /** Procura o deslocamento que mais aproxima o recorte de alguma arte. */
    private void shift(Try t, int[][][] imgs) {
        int[] img = imgs[t.candidate][t.rot], box = ART_BOXES[t.box];
        int cx = 0, cy = 0;
        for (int step : new int[]{STEP, FINE}) {
            int ox = cx, oy = cy;
            for (int dy = oy - step; dy <= oy + step; dy += step)
                for (int dx = ox - step; dx <= ox + step; dx += step) {
                    if (dx == ox && dy == oy) continue;
                    long[] q = hashAt(img, box, dx, dy);
                    int d = bestDistance(q);
                    if (d < t.dist) {
                        t.dist = d;
                        t.hash = q;
                        cx = dx;
                        cy = dy;
                    }
                }
        }
    }
}
