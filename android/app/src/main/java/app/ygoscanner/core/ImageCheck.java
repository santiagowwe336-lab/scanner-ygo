package app.ygoscanner.core;

/**
 * Mede a imagem da carta num quadro, para explicar na tela por que ela não está sendo
 * reconhecida: escura, com reflexo forte sobre a arte, sem foco, tremida.
 */
public final class ImageCheck {
    private ImageCheck() {}

    // [SUPOSIÇÃO] Limites escolhidos no PC com quadros sintéticos (17 cartas x 5 fundos x 7 defeitos);
    // ainda não conferidos com a câmera de um celular. Só servem para sugerir a causa.
    /** Brilho médio da carta inteira (0-255) abaixo do qual a imagem é "escura". Escuras: 21-37; boas: 91+. */
    static final double DARK = 50;
    /**
     * Pixel estourado (reflexo) e a fração deles na arte que já atrapalha. Com 0,09: 42/51 quadros com
     * reflexo marcados, 1/306 sem reflexo (arte muito clara, como Effect Veiler, chega a 0,091).
     */
    static final int GLARE_LEVEL = 250;
    static final double GLARE_FRACTION = 0.09;
    /**
     * Nitidez relativa (ver {@link Look#sharpness}) abaixo da qual a imagem está "sem foco". Com 0,25:
     * 48/51 desfocadas marcadas; das nítidas, só Mirror Force (arte quase sem detalhe, 0,17).
     */
    static final double BLUR = 0.25;

    private static final int[] ART = {50, 111, 371, 432};

    /** Como estava a imagem num quadro. */
    public static final class Look {
        /** Algo com cara de carta na moldura (contorno marcado) */
        public boolean present;
        /** Câmera ou carta em movimento */
        public boolean moving;
        public boolean dark, glare, blurry;
        /** Brilho médio da carta; fração de pixels estourados na arte. */
        public double mean, glareFraction;
        /**
         * Nitidez da arte independente do contraste: a energia das diferenças entre vizinhos
         * dividida pela variação total, em unidades do desvio-padrão da arte. Uma borda que
         * ocupa w pixels dá ~1/w: a imagem fora de foco espalha as bordas e o número cai.
         */
        public double sharpness;
    }

    /**
     * Mede um recorte da carta em cinza 421x614 (como veio da câmera; rotated = a carta estava de
     * cabeça para baixo, então a arte está na parte de baixo).
     */
    public static Look measure(int[] card, boolean rotated) {
        Look l = new Look();
        int w = CardLocator.CARD_W, h = CardLocator.CARD_H;
        if (card == null || card.length != w * h) return l;
        long all = 0;
        for (int v : card) all += v;
        l.mean = all / (double) card.length;
        int x0 = ART[0], x1 = ART[2], y0 = rotated ? h - ART[3] : ART[1], y1 = rotated ? h - ART[1] : ART[3];
        double sum = 0, sum2 = 0, tv = 0, energy = 0;
        int n = 0, bright = 0;
        for (int y = y0; y < y1 - 1; y++) {
            int o = y * w;
            for (int x = x0; x < x1 - 1; x++) {
                int v = card[o + x];
                sum += v;
                sum2 += (double) v * v;
                if (v >= GLARE_LEVEL) bright++;
                int dx = card[o + x + 1] - v, dy = card[o + w + x] - v;
                tv += Math.abs(dx) + Math.abs(dy);
                energy += dx * dx + dy * dy;
                n++;
            }
        }
        double mean = sum / n, std = Math.sqrt(Math.max(1e-9, sum2 / n - mean * mean));
        l.glareFraction = bright / (double) n;
        l.sharpness = tv > 0 ? energy / tv / std : 0;
        l.dark = l.mean < DARK;
        l.glare = l.glareFraction >= GLARE_FRACTION;
        // Escura, a imagem perde contraste e a medida de nitidez não vale.
        l.blurry = !l.dark && std > 8 && l.sharpness < BLUR;
        return l;
    }
}
