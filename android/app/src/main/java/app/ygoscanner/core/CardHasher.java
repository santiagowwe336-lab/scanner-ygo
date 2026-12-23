package app.ygoscanner.core;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * pHash + dHash (16x16 cada, 512 bits) iguais aos da biblioteca Python "imagehash",
 * que gerou o índice no PC (build_index.py). Por isso o cinza e o redimensionamento
 * imitam o Pillow: cinza "L" e Lanczos com antialias, arredondando a cada passada.
 * Java puro (sem Android), para poder ser testado no PC.
 */
public final class CardHasher {
    public static final int HASH_SIZE = 16;
    public static final int WORDS = 8; // 512 bits em 8 longs
    private static final int PH = HASH_SIZE * 4; // pHash usa imagem 64x64 (highfreq_factor = 4)
    private static final double[][] COS = new double[HASH_SIZE][PH];

    static {
        for (int k = 0; k < HASH_SIZE; k++)
            for (int n = 0; n < PH; n++)
                COS[k][n] = Math.cos(Math.PI * k * (2 * n + 1) / (2.0 * PH));
    }

    private CardHasher() {}

    /** Cinza no padrão do Pillow (modo "L"). */
    public static int gray(int argb) {
        int r = (argb >> 16) & 0xff, g = (argb >> 8) & 0xff, b = argb & 0xff;
        return (r * 19595 + g * 38470 + b * 7471 + 0x8000) >> 16;
    }

    public static int[] grayOf(int[] argb) {
        int[] out = new int[argb.length];
        for (int i = 0; i < argb.length; i++) out[i] = gray(argb[i]);
        return out;
    }

    private static double lanczos(double x) {
        if (x >= -3.0 && x < 3.0) return sinc(x) * sinc(x / 3.0);
        return 0.0;
    }

    private static double sinc(double x) {
        if (x == 0.0) return 1.0;
        x *= Math.PI;
        return Math.sin(x) / x;
    }

    /** Coeficientes como no precompute_coeffs do Pillow: [xmin, xcount] por saída + pesos. */
    private static final class Coeffs {
        final int[] min, count;
        final double[][] k;

        Coeffs(int inSize, int outSize) {
            double scale = (double) inSize / outSize;
            double filterscale = Math.max(scale, 1.0);
            double support = 3.0 * filterscale;
            double ss = 1.0 / filterscale;
            min = new int[outSize];
            count = new int[outSize];
            k = new double[outSize][];
            for (int xx = 0; xx < outSize; xx++) {
                double center = (xx + 0.5) * scale;
                int xmin = (int) (center - support + 0.5);
                if (xmin < 0) xmin = 0;
                int xmax = (int) (center + support + 0.5);
                if (xmax > inSize) xmax = inSize;
                xmax -= xmin;
                double[] w = new double[xmax];
                double ww = 0;
                for (int x = 0; x < xmax; x++) {
                    w[x] = lanczos((x + xmin - center + 0.5) * ss);
                    ww += w[x];
                }
                if (ww != 0) for (int x = 0; x < xmax; x++) w[x] /= ww;
                min[xx] = xmin;
                count[xx] = xmax;
                k[xx] = w;
            }
        }
    }

    private static int clip8(double v) {
        long r = Math.round(v);
        return r < 0 ? 0 : (r > 255 ? 255 : (int) r);
    }

    /** Os mesmos tamanhos se repetem a cada quadro: guarda os pesos já calculados. */
    private static final Map<Long, Coeffs> COEFFS = new ConcurrentHashMap<>();

    private static Coeffs coeffs(int in, int out) {
        long key = ((long) in << 32) | out;
        Coeffs c = COEFFS.get(key);
        if (c == null) {
            if (COEFFS.size() > 256) COEFFS.clear();
            c = new Coeffs(in, out);
            COEFFS.put(key, c);
        }
        return c;
    }

    /**
     * Redimensiona um recorte (x0, y0, cw, ch) de uma imagem cinza (largura stride) para dw x dh,
     * com Lanczos: passada horizontal e depois vertical, como o Pillow.
     */
    public static int[] resize(int[] src, int stride, int x0, int y0, int cw, int ch, int dw, int dh) {
        Coeffs hx = coeffs(cw, dw), vy = coeffs(ch, dh);
        int[] tmp = new int[dw * ch];
        for (int y = 0; y < ch; y++) {
            int row = (y0 + y) * stride + x0;
            for (int xx = 0; xx < dw; xx++) {
                double s = 0;
                double[] w = hx.k[xx];
                int base = row + hx.min[xx];
                for (int i = 0; i < hx.count[xx]; i++) s += src[base + i] * w[i];
                tmp[y * dw + xx] = clip8(s);
            }
        }
        int[] out = new int[dw * dh];
        for (int yy = 0; yy < dh; yy++) {
            double[] w = vy.k[yy];
            int ymin = vy.min[yy], n = vy.count[yy];
            for (int x = 0; x < dw; x++) {
                double s = 0;
                for (int i = 0; i < n; i++) s += tmp[(ymin + i) * dw + x] * w[i];
                out[yy * dw + x] = clip8(s);
            }
        }
        return out;
    }

    /** Hash de 512 bits (pHash depois dHash, linha a linha) do recorte, empacotado como o np.packbits. */
    public static long[] hash(int[] gray, int stride, int x0, int y0, int cw, int ch) {
        boolean[] bits = new boolean[512];
        // pHash: DCT-II 2D da imagem 64x64; fica com o canto 16x16 e compara com a mediana.
        int[] p = resize(gray, stride, x0, y0, cw, ch, PH, PH);
        double[][] a = new double[HASH_SIZE][PH];
        for (int k = 0; k < HASH_SIZE; k++)
            for (int x = 0; x < PH; x++) {
                double s = 0;
                for (int y = 0; y < PH; y++) s += p[y * PH + x] * COS[k][y];
                a[k][x] = 2 * s;
            }
        double[] d = new double[HASH_SIZE * HASH_SIZE];
        for (int ky = 0; ky < HASH_SIZE; ky++)
            for (int kx = 0; kx < HASH_SIZE; kx++) {
                double s = 0;
                for (int x = 0; x < PH; x++) s += a[ky][x] * COS[kx][x];
                d[ky * HASH_SIZE + kx] = 2 * s;
            }
        double[] sorted = d.clone();
        Arrays.sort(sorted);
        double med = (sorted[127] + sorted[128]) / 2.0;
        for (int i = 0; i < 256; i++) bits[i] = d[i] > med;
        // dHash: 17x16, compara cada pixel com o da esquerda.
        int[] q = resize(gray, stride, x0, y0, cw, ch, HASH_SIZE + 1, HASH_SIZE);
        for (int y = 0; y < HASH_SIZE; y++)
            for (int x = 0; x < HASH_SIZE; x++)
                bits[256 + y * HASH_SIZE + x] = q[y * (HASH_SIZE + 1) + x + 1] > q[y * (HASH_SIZE + 1) + x];
        long[] out = new long[WORDS];
        for (int i = 0; i < 512; i++)
            if (bits[i]) out[i >> 6] |= 1L << (63 - (i & 63));
        return out;
    }

    public static int distance(long[] a, long[] b) {
        int d = 0;
        for (int i = 0; i < WORDS; i++) d += Long.bitCount(a[i] ^ b[i]);
        return d;
    }
}
