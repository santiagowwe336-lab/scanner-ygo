package app.ygoscanner.core;

import java.util.Arrays;

/**
 * Moldura-guia na tela e localização da carta dentro dela. Java puro.
 * Retângulos como float[]{esquerda, topo, direita, baixo}; quadriláteros como
 * float[]{x0,y0, x1,y1, x2,y2, x3,y3} (cantos: sup. esq., sup. dir., inf. dir., inf. esq.).
 */
public final class CardLocator {
    public static final int CARD_W = 421, CARD_H = 614; // proporção 59 x 86 mm
    /** Quanto a área analisada passa da moldura em cada lado (fração da moldura). */
    public static final float MARGIN = 0.15f;
    /** Largura da borda escura da carta, em unidades de 421x614 (a moldura colorida começa depois). */
    static final float BORDER = 15f;
    private static final int DILATE = 9;
    /** Contornos esperados (unidades 421x614): carta, borda interna, janela da arte normal e pendulum. */
    private static final float[][] OUTLINES = {
            {0, 0, CARD_W, CARD_H}, {BORDER, BORDER, CARD_W - BORDER, CARD_H - BORDER}};
    private static final float[][] WINDOWS = {{50, 111, 371, 432}, {28, 108, 393, 382}};
    // [SUPOSIÇÃO] Limites para "há uma carta na moldura", ajustados com quadros sintéticos no PC
    // (carta sobre fundos lisos e com textura); ainda não conferidos com a câmera de um celular.
    // Quadros vazios deram razão até 1,26 (papel com texto); cartas, de 1,3 (desfocada) a 5.
    static final double PRESENT_MIN = 15, PRESENT_RATIO = 1.35;

    private CardLocator() {}

    /** Moldura centralizada com a proporção da carta, a mesma na tela e na análise. */
    public static float[] guide(float w, float h) {
        float gw = w * 0.80f, gh = gw * CARD_H / CARD_W;
        if (gh > h * 0.90f) {
            gh = h * 0.90f;
            gw = gh * CARD_W / CARD_H;
        }
        float l = (w - gw) / 2f, t = (h - gh) / 2f;
        return new float[]{l, t, l + gw, t + gh};
    }

    /**
     * Área analisada num quadro em pé de W x H: a moldura com folga de MARGIN em volta.
     * Devolve {l, t, r, b, k}: k é a escala em que a moldura fica com CARD_H px de altura.
     */
    public static float[] workRegion(float W, float H) {
        float[] g = guide(W, H);
        float gw = g[2] - g[0], gh = g[3] - g[1];
        return new float[]{Math.max(0, g[0] - MARGIN * gw), Math.max(0, g[1] - MARGIN * gh),
                Math.min(W, g[2] + MARGIN * gw), Math.min(H, g[3] + MARGIN * gh), CARD_H / gh};
    }

    /** A moldura nas coordenadas da imagem de trabalho (área de workRegion já na escala k). */
    public static float[] guideInWork(float W, float H) {
        float[] g = guide(W, H), r = workRegion(W, H);
        float k = r[4];
        return new float[]{(g[0] - r[0]) * k, (g[1] - r[1]) * k, (g[2] - r[0]) * k, (g[3] - r[1]) * k};
    }

    /**
     * Cantos no quadro já girado para ficar em pé levados para o quadro do sensor. crop = {esquerda, topo,
     * largura, altura} da área do sensor em uso; rot = graus que ela precisa girar, no sentido horário,
     * para ficar em pé.
     */
    public static float[] toSensor(float[] quad, int[] crop, int rot) {
        int l = crop[0], t = crop[1], w = crop[2], h = crop[3];
        float[] out = new float[8];
        for (int i = 0; i < 8; i += 2) {
            float x = quad[i], y = quad[i + 1];
            out[i] = l + (rot == 90 ? y : rot == 180 ? w - x : rot == 270 ? w - y : x);
            out[i + 1] = t + (rot == 90 ? h - x : rot == 180 ? h - y : rot == 270 ? x : y);
        }
        return out;
    }

    public static float[] quadOf(float[] r) {
        return new float[]{r[0], r[1], r[2], r[1], r[2], r[3], r[0], r[3]};
    }

    /**
     * Acha a carta perto da moldura (imagem cinza w x h). Cada hipótese (centro, altura, ângulo)
     * com a proporção da carta é pontuada como um molde de bordas: força média no lado MAIS FRACO
     * do contorno da carta (externo, ou a borda interna quando o fundo escuro apaga a externa)
     * somada à da janela da arte (normal ou pendulum) na posição que essa hipótese prevê.
     * Linhas internas soltas (caixa de texto, lateral da arte) não satisfazem as duas ao mesmo
     * tempo. Devolve o quadrilátero externo da carta.
     */
    public static float[] locate(int[] g, int w, int h, float[] guide) {
        return candidates(g, w, h, guide, 1).quad(0);
    }

    /**
     * Hipóteses para o ArtMatcher, em ordem: as n melhores DISTINTAS do ajuste e, por último, a
     * própria moldura. Em cartas com moldura interna forte (Link, Xyz) a borda externa pode perder
     * por pouco; quem decide é o ArtMatcher, comparando a arte com o índice. O ajuste fino (com
     * ângulo) de cada uma só é feito quando ela é pedida.
     */
    public static final class Candidates {
        private final int[] mag;
        private int[] m3;
        private final int w, h;
        private final float[][] coarse, fine;
        private final float[] guide;
        /** Pontuação (bordas) da melhor hipótese e a mediana de todas: com uma carta na moldura,
         * a melhor se destaca; num fundo vazio, liso ou com textura, fica perto da mediana. */
        public final double best, median;

        Candidates(int[] mag, int w, int h, float[][] coarse, float[] guide, double best, double median) {
            this.mag = mag;
            this.w = w;
            this.h = h;
            this.coarse = coarse;
            this.fine = new float[coarse.length][];
            this.guide = guide;
            this.best = best;
            this.median = median;
        }

        /** Parece haver uma carta na moldura (contorno e janela da arte bem marcados)? */
        public boolean cardLike() {
            return best >= PRESENT_MIN && best >= PRESENT_RATIO * median;
        }

        public int count() {
            return coarse.length + 1;
        }

        public float[] quad(int i) {
            if (i == coarse.length) return quadOf(guide);
            if (fine[i] == null) {
                if (m3 == null) m3 = dilate(dilate(mag, w, h, true, 1), w, h, false, 1);
                fine[i] = refine(m3, w, h, coarse[i][0], coarse[i][1], coarse[i][2]);
            }
            return fine[i];
        }
    }

    /** As 3 melhores hipóteses e a moldura. */
    public static Candidates candidates(int[] g, int w, int h, float[] guide) {
        return candidates(g, w, h, guide, 3);
    }

    public static Candidates candidates(int[] g, int w, int h, float[] guide, int n) {
        int[] gx = new int[w * h], gy = new int[w * h], mag = new int[w * h];
        for (int y = 1; y < h - 1; y++) {
            int o = y * w;
            for (int x = 1; x < w - 1; x++) {
                int a = Math.abs(g[o + x + 1] - g[o + x - 1]), b = Math.abs(g[o + w + x] - g[o - w + x]);
                gx[o + x] = a;
                gy[o + x] = b;
                mag[o + x] = Math.max(a, b);
            }
        }
        // Busca grossa, sem ângulo: bordas "engordadas" para tolerar carta um pouco torta.
        int[] dgx = dilate(gx, w, h, true, DILATE), dgy = dilate(gy, w, h, false, DILATE);
        long[] cgx = new long[(h + 1) * w], rgy = new long[h * (w + 1)];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                cgx[(y + 1) * w + x] = cgx[y * w + x] + dgx[y * w + x];
                rgy[y * (w + 1) + x + 1] = rgy[y * (w + 1) + x] + dgy[y * w + x];
            }
        float gw = guide[2] - guide[0], gh = guide[3] - guide[1];
        float gcx = (guide[0] + guide[2]) / 2f, gcy = (guide[1] + guide[3]) / 2f;
        float ratio = (float) CARD_W / CARD_H;
        int nh = (int) ((0.35f * gh) / 4) + 1, ny = (int) ((0.24f * gh) / 4) + 1, nx = (int) ((0.24f * gw) / 4) + 1;
        float h0 = 0.80f * gh, y0 = gcy - 0.12f * gh, x0 = gcx - 0.12f * gw;
        double[] score = new double[nh * ny * nx];
        for (int ih = 0; ih < nh; ih++)
            for (int iy = 0; iy < ny; iy++)
                for (int ix = 0; ix < nx; ix++) {
                    float ch = h0 + 4 * ih, cy = y0 + 4 * iy, cx = x0 + 4 * ix;
                    float k = ch / CARD_H, l = cx - ch * ratio / 2, t = cy - ch / 2;
                    score[(ih * ny + iy) * nx + ix] = bestAxis(cgx, rgy, w, h, l, t, k, OUTLINES)
                            + bestAxis(cgx, rgy, w, h, l, t, k, WINDOWS);
                }
        double best = 0;
        double[] sample = new double[(score.length + 6) / 7];
        int ns = 0;
        for (int i = 0; i < score.length; i++) {
            if (score[i] > best) best = score[i];
            if (i % 7 == 0) sample[ns++] = Math.max(0, score[i]);
        }
        Arrays.sort(sample, 0, ns);
        double median = ns > 0 ? sample[ns / 2] : 0;
        // As n melhores, suprimindo vizinhas (mesmo lugar e tamanho parecido = mesma hipótese).
        int rh = Math.max(1, Math.round(0.03f * gh / 4)), rxy = 3;
        float[][] picks = new float[n][];
        int found = 0;
        for (; found < n; found++) {
            int bi = -1;
            for (int i = 0; i < score.length; i++) if (score[i] > 0 && (bi < 0 || score[i] > score[bi])) bi = i;
            if (bi < 0) break;
            int ih = bi / (ny * nx), iy = (bi / nx) % ny, ix = bi % nx;
            for (int a = Math.max(0, ih - rh); a <= Math.min(nh - 1, ih + rh); a++)
                for (int b = Math.max(0, iy - rxy); b <= Math.min(ny - 1, iy + rxy); b++)
                    for (int c = Math.max(0, ix - rxy); c <= Math.min(nx - 1, ix + rxy); c++)
                        score[(a * ny + b) * nx + c] = -1;
            picks[found] = new float[]{x0 + 4 * ix, y0 + 4 * iy, h0 + 4 * ih};
        }
        float[][] coarse = new float[found][];
        System.arraycopy(picks, 0, coarse, 0, found);
        return new Candidates(mag, w, h, coarse, guide, best, median);
    }

    /** Ajuste fino com ângulo, amostrando os lados girados (mapa de bordas com 1 px de folga). */
    private static float[] refine(int[] m3, int w, int h, float bx, float by, float bh) {
        float[] p = {bx, by, bh, 0f};
        double s = fitScore(m3, w, h, p);
        for (float deg = -3f; deg <= 3.001f; deg += 0.75f)
            for (float ch = bh - 6; ch <= bh + 6.001f; ch += 3)
                for (float cy = by - 6; cy <= by + 6.001f; cy += 3)
                    for (float cx = bx - 6; cx <= bx + 6.001f; cx += 3) s = tryFit(m3, w, h, p, s, cx, cy, ch, deg);
        float px = p[0], py = p[1], ph = p[2], pd = p[3];
        for (float deg = pd - 0.375f; deg <= pd + 0.376f; deg += 0.375f)
            for (float ch = ph - 1.5f; ch <= ph + 1.51f; ch += 1.5f)
                for (float cy = py - 1; cy <= py + 1.001f; cy += 1)
                    for (float cx = px - 1; cx <= px + 1.001f; cx += 1) s = tryFit(m3, w, h, p, s, cx, cy, ch, deg);
        return boxQuad(p[0], p[1], p[2], p[3], OUTLINES[0]);
    }

    private static double fitScore(int[] mag, int w, int h, float[] p) {
        return bestQuad(mag, w, h, p[0], p[1], p[2], p[3], OUTLINES) + bestQuad(mag, w, h, p[0], p[1], p[2], p[3], WINDOWS);
    }

    /** Troca p pela hipótese (cx, cy, ch, deg) se ela pontuar mais; devolve a melhor pontuação. */
    private static double tryFit(int[] mag, int w, int h, float[] p, double best, float cx, float cy, float ch, float deg) {
        float[] q = {cx, cy, ch, deg};
        double s = fitScore(mag, w, h, q);
        if (s <= best) return best;
        System.arraycopy(q, 0, p, 0, 4);
        return s;
    }

    private static double bestAxis(long[] cgx, long[] rgy, int w, int h, float l, float t, float k, float[][] boxes) {
        double m = 0;
        for (float[] b : boxes)
            m = Math.max(m, axisScore(cgx, rgy, w, h, l + b[0] * k, t + b[1] * k, l + b[2] * k, t + b[3] * k));
        return m;
    }

    private static double bestQuad(int[] mag, int w, int h, float cx, float cy, float ch, float deg, float[][] boxes) {
        double m = 0;
        for (float[] b : boxes) m = Math.max(m, quadScore(mag, w, h, boxQuad(cx, cy, ch, deg, b)));
        return m;
    }

    /** Quadrilátero de uma caixa (unidades da carta) para a carta centrada em (cx, cy), altura ch, girada deg. */
    private static float[] boxQuad(float cx, float cy, float ch, float deg, float[] b) {
        double a = Math.toRadians(deg), c = Math.cos(a), s = Math.sin(a);
        float k = ch / CARD_H;
        float[][] p = {{b[0], b[1]}, {b[2], b[1]}, {b[2], b[3]}, {b[0], b[3]}};
        float[] q = new float[8];
        for (int i = 0; i < 4; i++) {
            float px = (p[i][0] - CARD_W / 2f) * k, py = (p[i][1] - CARD_H / 2f) * k;
            q[2 * i] = (float) (cx + px * c - py * s);
            q[2 * i + 1] = (float) (cy + px * s + py * c);
        }
        return q;
    }

    /**
     * Máximo numa janela de ±r na horizontal ou na vertical (valores >= 0). Algoritmo de
     * van Herk/Gil-Werman: blocos de 2r+1, máximos acumulados para a frente e para trás.
     */
    private static int[] dilate(int[] a, int w, int h, boolean horizontal, int r) {
        int[] o = new int[a.length];
        int step = horizontal ? 1 : w, n = horizontal ? w : h, lines = horizontal ? h : w, lineStep = horizontal ? w : 1;
        int K = 2 * r + 1, m = n + 2 * r;
        int[] pad = new int[m], fwd = new int[m], back = new int[m]; // pad: zeros nas pontas
        for (int li = 0; li < lines; li++) {
            int base = li * lineStep;
            for (int i = 0; i < n; i++) pad[i + r] = a[base + i * step];
            for (int i = 0; i < m; i++) fwd[i] = i % K == 0 ? pad[i] : Math.max(fwd[i - 1], pad[i]);
            for (int i = m - 1; i >= 0; i--) back[i] = i == m - 1 || (i + 1) % K == 0 ? pad[i] : Math.max(back[i + 1], pad[i]);
            for (int i = 0; i < n; i++) o[base + i * step] = Math.max(back[i], fwd[i + 2 * r]);
        }
        return o;
    }

    /** Média da borda no lado mais fraco de um retângulo reto (somas acumuladas). */
    private static double axisScore(long[] cgx, long[] rgy, int w, int h, float l, float t, float r, float b) {
        int il = Math.round(l), it = Math.round(t), ir = Math.round(r), ib = Math.round(b);
        if (il < 1 || it < 1 || ir > w - 2 || ib > h - 2 || ir - il < 10 || ib - it < 10) return -1;
        double left = (cgx[ib * w + il] - cgx[it * w + il]) / (double) (ib - it);
        double right = (cgx[ib * w + ir] - cgx[it * w + ir]) / (double) (ib - it);
        double top = (rgy[it * (w + 1) + ir] - rgy[it * (w + 1) + il]) / (double) (ir - il);
        double bot = (rgy[ib * (w + 1) + ir] - rgy[ib * (w + 1) + il]) / (double) (ir - il);
        return Math.min(Math.min(left, right), Math.min(top, bot));
    }

    /** Média da borda no lado mais fraco de um quadrilátero (mapa já dilatado; amostra a cada 3 px). */
    private static double quadScore(int[] mag, int w, int h, float[] q) {
        for (int i = 0; i < 8; i += 2)
            if (q[i] < 0 || q[i + 1] < 0 || q[i] > w - 1 || q[i + 1] > h - 1) return -1;
        double min = Double.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            float x0 = q[2 * i], y0 = q[2 * i + 1], x1 = q[(2 * i + 2) % 8], y1 = q[(2 * i + 3) % 8];
            int n = Math.max(2, (int) (Math.hypot(x1 - x0, y1 - y0) / 3));
            float dx = (x1 - x0) / n, dy = (y1 - y0) / n, x = x0 + dx / 2 + 0.5f, y = y0 + dy / 2 + 0.5f;
            long sum = 0;
            for (int k = 0; k < n; k++, x += dx, y += dy) sum += mag[(int) y * w + (int) x];
            min = Math.min(min, sum / (double) n);
        }
        return min;
    }

    public static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** Reamostra (bilinear) o quadrilátero da imagem cinza para ow x oh. */
    public static int[] resample(int[] g, int w, int h, float[] q, int ow, int oh) {
        if (q.length == 4) q = quadOf(q);
        int[] out = new int[ow * oh];
        for (int y = 0; y < oh; y++) {
            float v = (y + 0.5f) / oh;
            for (int x = 0; x < ow; x++) {
                float u = (x + 0.5f) / ow;
                // interpolação bilinear dos 4 cantos
                float topX = q[0] + u * (q[2] - q[0]), topY = q[1] + u * (q[3] - q[1]);
                float botX = q[6] + u * (q[4] - q[6]), botY = q[7] + u * (q[5] - q[7]);
                float fx = topX + v * (botX - topX) - 0.5f, fy = topY + v * (botY - topY) - 0.5f;
                int x0 = (int) Math.floor(fx), y0 = (int) Math.floor(fy);
                float tx = fx - x0, ty = fy - y0;
                int xa = clamp(x0, 0, w - 1), xb = clamp(x0 + 1, 0, w - 1);
                int ya = clamp(y0, 0, h - 1), yb = clamp(y0 + 1, 0, h - 1);
                float top = g[ya * w + xa] * (1 - tx) + g[ya * w + xb] * tx;
                float bot = g[yb * w + xa] * (1 - tx) + g[yb * w + xb] * tx;
                out[y * ow + x] = Math.round(top * (1 - ty) + bot * ty);
            }
        }
        return out;
    }

    public static int[] rotate180(int[] img) {
        int[] o = new int[img.length];
        for (int i = 0; i < img.length; i++) o[i] = img[img.length - 1 - i];
        return o;
    }
}
