package app.ygoscanner.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Um quadro da câmera do começo ao fim: acha a carta, compara a arte, lê o texto se for preciso e avisa
 * o motor. Java puro: a câmera e o OCR entram por interfaces, e tudo pode ser testado no PC.
 */
public final class FrameScanner {

    /** O leitor de texto (no celular, o ML Kit). */
    public interface TextSource {
        /** Lê um trecho do quadro. A altura de cada linha é relativa a ele: 0 = topo, 1 = base. */
        List<CardText.Line> read(TextRegion region) throws Exception;
    }

    /** Recorta do quadro a foto da carta para mostrar na tela. */
    public interface PhotoSource {
        /** card: os cantos no quadro em pé, na ordem da carta em pé (sup. esq., sup. dir., inf. dir., inf. esq.). */
        Object photo(float[] card);
    }

    private static final int THUMB_W = 24, THUMB_H = 35, MAX_FAILURES = 5;

    private final ArtMatcher matcher;
    private final CardText.Reader reader;
    private final ScanEngine engine;
    private int[] thumb;
    private int failures, turn;
    private long frames;

    public FrameScanner(ArtMatcher matcher, CardText.Reader reader, ScanEngine engine) {
        this.matcher = matcher;
        this.reader = reader;
        this.engine = engine;
    }

    /**
     * gray: a área de {@link CardLocator#workRegion} do quadro em pé (frameW x frameH), em cinza, na escala
     * em que a moldura tem a altura padrão. Devolve o contorno da carta reconhecida em frações do quadro
     * (x0, y0, ... x3, y3), ou null.
     */
    public float[] scan(int[] gray, int w, int h, int frameW, int frameH, TextSource text, PhotoSource photo, double now) {
        float[] region = CardLocator.workRegion(frameW, frameH), guide = CardLocator.guideInWork(frameW, frameH);
        float left = region[0], top = region[1], k = region[4];
        boolean moving = moving(gray, w, h, guide);
        CardLocator.Candidates quads = CardLocator.candidates(gray, w, h, guide);
        ArtMatcher.Match art = matcher.identify(quads.count(),
                i -> CardLocator.resample(gray, w, h, quads.quad(i), CardLocator.CARD_W, CardLocator.CARD_H));
        float[] quad = quads.quad(art.candidate), card = new float[8], outline = new float[8];
        for (int i = 0; i < 4; i++) {
            int j = art.rotated ? (i + 2) % 4 : i;
            card[2 * i] = left + quad[2 * j] / k;
            card[2 * i + 1] = top + quad[2 * j + 1] / k;
            outline[2 * i] = card[2 * i] / frameW;
            outline[2 * i + 1] = card[2 * i + 1] / frameH;
        }
        ImageCheck.Look look = ImageCheck.measure(art.image, art.rotated);
        look.present = quads.cardLike();
        look.moving = moving;
        long id = ++frames; // depois do próximo quadro, a imagem deste já não existe
        ScanEngine.Frame frame = new ScanEngine.Frame(art, look, () -> id == frames ? photo.photo(card) : null);

        ScanEngine.Request want = engine.request(frame, now);
        CardText read = want == null ? null : read(want, card, art.pendulum, text, now);
        engine.onFrame(frame, read, now);
        engine.tick(now);
        return engine.possible(frame).isEmpty() ? null : outline;
    }

    /** Lê a carta e, se o código não apareceu, procura-o de novo só na linha dele, ampliada. */
    private CardText read(ScanEngine.Request want, float[] card, boolean pendulum, TextSource source, double now) {
        CardText t;
        turn++;
        try {
            t = reader.read(want.codeOnly ? new ArrayList<>() : lines(source, TextRegion.page(card, want.whole)), want.cards);
            for (int i = 0; i < (want.codeOnly ? 2 : 1) && !t.hasCode(); i++) {
                // Sem saber qual é a carta, a arte também não diz se é de Pêndulo: alterna os dois lugares.
                boolean guess = want.cards.isEmpty(), low = guess ? turn % 2 == 0 : pendulum;
                boolean tight = ((guess ? turn / 2 : turn) + i) % 2 == 0;
                reader.readCodes(t, lines(source, TextRegion.code(card, low, tight)), want.cards);
            }
            failures = 0;
            return t;
        } catch (Exception e) {
            engine.log("OCR falhou: " + e);
            if (++failures >= MAX_FAILURES && engine.ocrOk) {
                engine.ocrOk = false;
                engine.flash("O leitor de texto não está funcionando: as cartas serão salvas sem a edição.", now);
            }
            return null;
        }
    }

    /** As linhas do trecho, com a altura contada na carta. */
    private static List<CardText.Line> lines(TextSource source, TextRegion r) throws Exception {
        List<CardText.Line> out = new ArrayList<>();
        for (CardText.Line l : source.read(r)) out.add(new CardText.Line(l.text, l.words, r.from + l.y * (r.to - r.from)));
        return out;
    }

    /** A imagem mudou muito desde o quadro anterior (câmera ou carta em movimento)? */
    private boolean moving(int[] gray, int w, int h, float[] g) {
        int[] t = new int[THUMB_W * THUMB_H];
        float sx = (g[2] - g[0]) / THUMB_W, sy = (g[3] - g[1]) / THUMB_H;
        for (int y = 0; y < THUMB_H; y++)
            for (int x = 0; x < THUMB_W; x++) {
                int xx = CardLocator.clamp(Math.round(g[0] + (x + 0.5f) * sx), 0, w - 1);
                int yy = CardLocator.clamp(Math.round(g[1] + (y + 0.5f) * sy), 0, h - 1);
                t[y * THUMB_W + x] = gray[yy * w + xx];
            }
        int[] prev = thumb;
        thumb = t;
        if (prev == null) return false;
        long diff = 0;
        for (int i = 0; i < t.length; i++) diff += Math.abs(t[i] - prev[i]);
        return diff / (double) t.length > 18;
    }
}
