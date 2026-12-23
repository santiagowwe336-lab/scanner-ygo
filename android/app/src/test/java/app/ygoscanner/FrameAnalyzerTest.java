package app.ygoscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;

import androidx.camera.core.ImageInfo;
import androidx.camera.core.ImageProxy;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import app.ygoscanner.core.ArtMatcher;
import app.ygoscanner.core.CardHasher;
import app.ygoscanner.core.CardLocator;
import app.ygoscanner.core.CardText;
import app.ygoscanner.core.Catalog;
import app.ygoscanner.core.CodeReader;
import app.ygoscanner.core.CollectionStore;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.FrameScanner;
import app.ygoscanner.core.LanguageModel;
import app.ygoscanner.core.NameIndex;
import app.ygoscanner.core.ScanEngine;

/**
 * Um quadro da câmera do sensor até a carta salva: giro, recorte, sobra no fim das linhas e foto. As cartas são
 * desenhadas aqui; o ML Kit não roda no PC, então o app se comporta como num celular em que ele não abre.
 */
public class FrameAnalyzerTest extends ScreenTest {
    private static final int CARDS = 12, ART = 321;
    private static final int[] CORNERS = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW};
    /** O quadro em pé, como a tela o mostra. */
    private static final int W = 720, H = 1112;

    private CollectionStore store;
    private FrameAnalyzer analyzer;
    private int closed;

    @Before
    public void setUp() throws Exception {
        StringBuilder cards = new StringBuilder();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream hashes = new DataOutputStream(bytes);
        hashes.writeBytes("YGOH");
        for (int v : new int[]{1, CARDS, CardHasher.WORDS * 8}) hashes.writeInt(v);
        for (int i = 0; i < CARDS; i++) {
            cards.append(i + 1).append("\tCarta ").append(i).append("\tnormal\t").append(i + 1).append("\t\t\t\t\t\t\t0:00").append(i % 10).append(":0\n");
            int[] px = new int[ART * ART];
            art(i).getPixels(px, 0, ART, 0, 0, ART, ART);
            hashes.writeInt(i);
            for (long h : CardHasher.hash(CardHasher.grayOf(px), ART, 0, 0, ART, ART)) hashes.writeLong(h);
        }
        Catalog cat = Catalog.load(text("TEST\tTeste\tEN,PT\t2024-01-01\n"), text("Common\n"), text(cards.toString()),
                new ByteArrayInputStream(bytes.toByteArray()));
        CodeReader.Index codes = new CodeReader.Index(cat);
        store = new CollectionStore(folder());
        ScanEngine engine = new ScanEngine(cat, store, new EntryRules(cat, codes), (c, h) -> {});
        try (InputStream in = new FileInputStream("src/main/assets/language.tsv")) {
            CardText.Reader reader = new CardText.Reader(cat, codes, new NameIndex(cat), new LanguageModel(in));
            analyzer = new FrameAnalyzer(engine, store, new FrameScanner(new ArtMatcher(cat), reader, engine));
        }
    }

    private static InputStream text(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ a cena

    /** Uma arte inventada: manchas sorteadas. */
    private static Bitmap art(int seed) {
        Random r = new Random(100 + seed);
        Bitmap b = Bitmap.createBitmap(ART, ART, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF808080);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < 40; i++) {
            p.setColor(0xFF000000 | r.nextInt(0x1000000));
            c.drawCircle(r.nextInt(ART), r.nextInt(ART), 15 + r.nextInt(50), p);
        }
        return b;
    }

    private static void rect(Canvas c, int l, int t, int r, int b, int color) {
        Paint p = new Paint();
        p.setColor(color);
        c.drawRect(l, t, r, b, p);
    }

    /** Uma carta com essa arte e um quadrado de cada cor nos cantos, para conferir se a foto sai em pé. */
    private static Bitmap card(int n) {
        int w = CardLocator.CARD_W, h = CardLocator.CARD_H;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF101014);
        rect(c, 15, 15, w - 15, h - 15, 0xFFCDA765);
        rect(c, 46, 107, 375, 436, 0xFF2A2015);
        c.drawBitmap(art(n), 50, 111, null);
        rect(c, 35, 462, w - 35, h - 35, 0xFFEFE4C8);
        rect(c, 18, 18, 58, 58, CORNERS[0]);
        rect(c, w - 58, 18, w - 18, 58, CORNERS[1]);
        rect(c, w - 58, h - 58, w - 18, h - 18, CORNERS[2]);
        rect(c, 18, h - 58, 58, h - 18, CORNERS[3]);
        return b;
    }

    /** O que a câmera entrega: essa carta quase na moldura, um pouco torta, com o sensor girado. */
    private ImageProxy frame(int n, float tilt, int rotation) {
        Bitmap card = card(n);
        float[] guide = CardLocator.guide(W, H);
        float k = 0.97f * (guide[3] - guide[1]) / card.getHeight();
        Matrix place = new Matrix();
        place.postTranslate(-card.getWidth() / 2f, -card.getHeight() / 2f);
        place.postScale(k, k);
        place.postRotate(tilt);
        place.postTranslate(W / 2f + 5, H / 2f - 7);

        boolean lying = rotation == 90 || rotation == 270;
        int cw = lying ? H : W, ch = lying ? W : H; // o recorte visível, no sensor
        Rect crop = new Rect(84, 40, 84 + cw, 40 + ch);
        int sw = cw + 200, sh = ch + 90;
        Matrix toSensor = new Matrix();
        toSensor.postTranslate(-W / 2f, -H / 2f);
        toSensor.postRotate(-rotation);
        toSensor.postTranslate(crop.exactCenterX(), crop.exactCenterY());
        Bitmap sensor = Bitmap.createBitmap(sw + 24, sh, Bitmap.Config.ARGB_8888); // sobra no fim de cada linha, como em muitos celulares
        Canvas c = new Canvas(sensor);
        c.drawColor(0xFF77736E);
        c.concat(toSensor);
        c.drawBitmap(card, place, new Paint(Paint.FILTER_BITMAP_FLAG));

        int stride = sensor.getRowBytes();
        ByteBuffer pixels = ByteBuffer.allocateDirect(stride * sh);
        sensor.copyPixelsToBuffer(pixels);
        ImageProxy.PlaneProxy plane = fake(ImageProxy.PlaneProxy.class, (p, m, a) ->
                m.getName().equals("getRowStride") ? (Object) stride : m.getName().equals("getPixelStride") ? 4 : pixels);
        ImageInfo info = fake(ImageInfo.class, (p, m, a) -> rotation);
        return fake(ImageProxy.class, (p, m, a) -> {
            switch (m.getName()) {
                case "getCropRect": return crop;
                case "getImageInfo": return info;
                case "getPlanes": return new ImageProxy.PlaneProxy[]{plane};
                case "getWidth": return sw;
                case "getHeight": return sh;
                case "close":
                    closed++;
                    return null;
                default: throw new UnsupportedOperationException(m.getName());
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, InvocationHandler h) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, h);
    }

    private FrameAnalyzer.Snapshot watch(ImageProxy frame, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            pass(200);
            analyzer.analyze(frame);
        }
        settle();
        return analyzer.snapshots().getValue();
    }

    // ------------------------------------------------------------------ testes

    @Test
    public void recognizesTheCardWhateverTheSensorRotation() throws Exception {
        for (int i = 0; i < 4; i++) {
            FrameAnalyzer.Snapshot s = watch(frame(i, i % 2 == 0 ? 1.5f : -1.5f, 90 * i), 8);
            String when = "sensor girado " + 90 * i;
            assertEquals(when, i + 1, store.size());
            assertEquals(when, "Carta " + i, s.last.name);
            upright(when, s.photo);
            assertNotNull(when, s.outline);
            assertTrue(when + ": contorno em " + s.outline[0] * W + ", " + s.outline[1] * H,
                    Math.abs(s.outline[0] * W - 85) < 25 && Math.abs(s.outline[1] * H - 145) < 25);
        }
        assertEquals("cada quadro volta para a câmera uma vez", 32, closed);
    }

    @Test
    public void photoIsUprightEvenIfTheCardIsNot() throws Exception {
        FrameAnalyzer.Snapshot s = watch(frame(5, 181, 90), 8);
        assertEquals("Carta 5", s.last.name);
        upright("carta de cabeça para baixo", s.photo);
    }

    private static void upright(String when, Bitmap photo) {
        assertNotNull(when, photo);
        float kx = photo.getWidth() / 421f, ky = photo.getHeight() / 614f;
        int[][] at = {{38, 38}, {383, 38}, {383, 576}, {38, 576}};
        for (int i = 0; i < 4; i++) {
            int c = photo.getPixel(Math.round(at[i][0] * kx), Math.round(at[i][1] * ky)), want = CORNERS[i];
            assertTrue(when + ", canto " + i + ": " + Integer.toHexString(c), (Color.red(c) > 128) == (Color.red(want) > 128)
                    && (Color.green(c) > 128) == (Color.green(want) > 128) && (Color.blue(c) > 128) == (Color.blue(want) > 128));
        }
    }

    @Test
    public void saysThatTheTextReaderIsNotWorking() throws Exception {
        FrameAnalyzer.Snapshot s = watch(frame(1, 0, 90), 8);
        assertEquals("O leitor de texto não está funcionando neste celular.", s.notes.get(0));
        assertEquals(EntryRules.Field.EDICAO, s.question.field);
    }

    @Test
    public void waitsWhileASheetIsOpenOrItIsPaused() throws Exception {
        analyzer.hold(true);
        assertNull(watch(frame(1, 0, 90), 8));
        analyzer.hold(false);
        analyzer.act((engine, now) -> engine.paused = true);
        assertTrue(watch(frame(1, 0, 90), 8).paused);
        assertEquals(0, store.size());
        assertEquals(16, closed);
        analyzer.act((engine, now) -> engine.paused = false);
        watch(frame(1, 0, 90), 8);
        assertEquals(1, store.size());
    }

    @Test
    public void explainsWhenTheImageCannotBeAnalyzed() throws Exception {
        ImageProxy broken = fake(ImageProxy.class, (p, m, a) -> {
            if (!m.getName().equals("close")) throw new IllegalStateException("formato inesperado");
            closed++;
            return null;
        });
        FrameAnalyzer.Snapshot s = watch(broken, 10);
        assertEquals("Não consigo analisar a imagem da câmera: formato inesperado", s.error);
        assertEquals(10, closed);
    }

    @Test
    public void actionErrorsReachTheScreen() throws Exception {
        analyzer.act((engine, now) -> {
            throw new IOException("sem espaço");
        });
        settle();
        assertEquals("Não deu certo: sem espaço", analyzer.snapshots().getValue().message);
    }
}
