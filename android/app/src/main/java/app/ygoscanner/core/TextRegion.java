package app.ygoscanner.core;

/**
 * Um trecho da carta para o OCR ler: onde fica no quadro da câmera, de que tamanho deve ser a imagem e que
 * tratamento ela recebe. O texto miúdo do código, logo abaixo da arte, some no meio de uma leitura da carta
 * inteira; ampliado e com mais contraste ele aparece (no PC, com o OCR do Windows e 140 impressões reais,
 * de 24 para 72 códigos lidos num quadro só).
 */
public final class TextRegion {
    private enum Contrast {NATURAL, ESTICADO, LOCAL}

    /** Largura da carta, em pixels, em que a leitura geral e a do código são feitas. */
    private static final float PAGE_MIN = 900, PAGE_MAX = 1400, CODE = 2500;
    private static final float MAX_ZOOM = 3;

    /** Cantos no quadro em pé, na ordem da carta em pé: sup. esq., sup. dir., inf. dir., inf. esq. */
    public final float[] quad;
    /** Tamanho da imagem a criar com esse trecho, já endireitado. */
    public final int width, height;
    /** Altura da carta em que o trecho começa e termina (0 = topo, 1 = base). */
    final float from, to;
    private final Contrast contrast;

    /** card: os cantos da carta, na mesma ordem; o trecho vai de (u0, v0) a (u1, v1), em frações dela. */
    private TextRegion(float[] card, float u0, float v0, float u1, float v1, float cardWidth, Contrast contrast) {
        float[] us = {u0, u1, u1, u0}, vs = {v0, v0, v1, v1};
        quad = new float[8];
        for (int i = 0; i < 8; i++) {
            float u = us[i / 2], v = vs[i / 2];
            int a = i % 2; // x ou y
            quad[i] = (1 - v) * ((1 - u) * card[a] + u * card[2 + a]) + v * ((1 - u) * card[6 + a] + u * card[4 + a]);
        }
        float zoom = Math.min(MAX_ZOOM, cardWidth / width(card));
        width = Math.max(32, Math.round((u1 - u0) * width(card) * zoom));
        height = Math.max(32, Math.round((v1 - v0) * (float) Math.hypot(card[6] - card[0], card[7] - card[1]) * zoom));
        from = v0;
        to = v1;
        this.contrast = contrast;
    }

    private static float width(float[] card) {
        return (float) Math.max(1, Math.hypot(card[2] - card[0], card[3] - card[1]));
    }

    /** A carta inteira, ou só a metade de baixo, onde ficam o código, o efeito e a senha. */
    static TextRegion page(float[] card, boolean whole) {
        float w = Math.max(PAGE_MIN, Math.min(PAGE_MAX, width(card)));
        return new TextRegion(card, -0.03f, whole ? -0.02f : 0.55f, 1.03f, 1.02f, w, Contrast.NATURAL);
    }

    /**
     * A linha do código: à direita, logo abaixo da arte; nas de Pêndulo, à esquerda, na linha do ATK. Há dois
     * recortes com tratamentos diferentes, porque o que um não deixa ler o outro costuma deixar.
     */
    static TextRegion code(float[] card, boolean pendulum, boolean tight) {
        if (tight) return pendulum ? new TextRegion(card, 0.05f, 0.915f, 0.42f, 0.965f, CODE, Contrast.LOCAL)
                : new TextRegion(card, 0.56f, 0.705f, 0.96f, 0.758f, CODE, Contrast.LOCAL);
        return pendulum ? new TextRegion(card, 0.04f, 0.895f, 0.60f, 0.99f, CODE, Contrast.ESTICADO)
                : new TextRegion(card, 0.35f, 0.69f, 1f, 0.785f, CODE, Contrast.ESTICADO);
    }

    /** A imagem precisa passar por {@link #enhance} antes do OCR. */
    public boolean enhanced() {
        return contrast != Contrast.NATURAL;
    }

    /** Põe em cinza e realça a imagem (width x height pixels ARGB), no próprio vetor. */
    public void enhance(int[] argb) {
        int[] g = CardHasher.grayOf(argb);
        if (contrast == Contrast.ESTICADO) stretch(g);
        else if (contrast == Contrast.LOCAL) local(g, width, height);
        for (int i = 0; i < argb.length; i++) argb[i] = 0xff000000 | g[i] * 0x10101;
    }

    /** O mais escuro vira preto e o mais claro, branco (sem contar os 2% e os 10% dos extremos). */
    private static void stretch(int[] g) {
        int[] count = new int[256];
        for (int v : g) count[v]++;
        int lo = level(count, g.length * 0.02), hi = Math.max(lo + 20, level(count, g.length * 0.90));
        for (int i = 0; i < g.length; i++) g[i] = CardLocator.clamp((g[i] - lo) * 255 / (hi - lo), 0, 255);
    }

    private static int level(int[] count, double pixels) {
        double n = 0;
        for (int v = 0; v < 256; v++) if ((n += count[v]) > pixels) return v;
        return 255;
    }

    /** Cada ponto em relação à média e à variação em volta dele: a borda escura e o reflexo deixam de atrapalhar. */
    private static void local(int[] g, int w, int h) {
        int r = Math.max(8, h / 3), s = w + 1;
        long[] sum = new long[s * (h + 1)], sq = new long[s * (h + 1)];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int v = g[y * w + x], i = (y + 1) * s + x + 1;
                sum[i] = v + sum[i - 1] + sum[i - s] - sum[i - s - 1];
                sq[i] = (long) v * v + sq[i - 1] + sq[i - s] - sq[i - s - 1];
            }
        for (int y = 0; y < h; y++) {
            int top = Math.max(0, y - r) * s, bottom = Math.min(h, y + r + 1) * s;
            for (int x = 0; x < w; x++) {
                int l = Math.max(0, x - r), e = Math.min(w, x + r + 1);
                double n = (e - l) * (double) ((bottom - top) / s);
                double mean = (sum[bottom + e] - sum[top + e] - sum[bottom + l] + sum[top + l]) / n;
                double dev = Math.sqrt(Math.max(0, (sq[bottom + e] - sq[top + e] - sq[bottom + l] + sq[top + l]) / n - mean * mean));
                g[y * w + x] = CardLocator.clamp((int) (150 + 50 * (g[y * w + x] - mean) / Math.max(12, dev)), 0, 255);
            }
        }
    }
}
