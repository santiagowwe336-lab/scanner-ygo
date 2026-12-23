package app.ygoscanner;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import app.ygoscanner.core.CardHasher;
import app.ygoscanner.core.CardLocator;
import app.ygoscanner.core.CardText;
import app.ygoscanner.core.Catalog;
import app.ygoscanner.core.CollectionStore;
import app.ygoscanner.core.Entry;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.FrameScanner;
import app.ygoscanner.core.ScanEngine;
import app.ygoscanner.core.TextRegion;

/**
 * Liga a câmera ao núcleo do scanner: endireita os recortes que ele pede, lê o texto com o ML Kit e publica
 * o que a tela deve mostrar. Fora {@link #act}, {@link #hold} e {@link #snapshots}, tudo roda na thread do
 * scanner.
 */
final class FrameAnalyzer implements ImageAnalysis.Analyzer, FrameScanner.TextSource, FrameScanner.PhotoSource {
    /** Sem novidade por tantos segundos: analisa menos quadros por segundo; deixa a tela do celular apagar. */
    private static final double REST = 5, SLEEP = 180;
    private static final double REST_STEP = 0.25;
    private static final int PHOTO_W = 300, PHOTO_H = 438;
    private static final int MAX_FAILURES = 10;

    /** Uma ação da pessoa sobre o scanner. */
    interface Action {
        void run(ScanEngine engine, double now) throws Exception;
    }

    /** O que a tela mostra, num instante. */
    static final class Snapshot {
        String status = "", trouble = "", message = "", error = "";
        ScanEngine.Tone tone = ScanEngine.Tone.NEUTRO;
        /** Há uma carta sendo lida, que já pode ser salva como está. */
        boolean reading;
        boolean paused, canUndo;
        /** Algo aconteceu há pouco: a tela do celular não deve apagar. */
        boolean awake;
        /** A última carta salva, como está agora na coleção; null se não há. */
        Entry last;
        Bitmap photo;
        List<String> notes = Collections.emptyList();
        EntryRules.Question question;
        /** Sugestões para a busca pelo nome. */
        List<Catalog.Card> guesses = Collections.emptyList();
        /** Quantas cartas o scanner já salvou desde que o app abriu. */
        int saves;
        int size, pending;
        /** Contorno da carta reconhecida, em frações da área da câmera; null se não há. */
        float[] outline;
    }

    private final ScanEngine engine;
    private final CollectionStore store;
    private final FrameScanner scanner;
    /** null se o ML Kit não funciona neste celular. */
    private final TextRecognizer ocr;
    private final MutableLiveData<Snapshot> snapshots = new MutableLiveData<>();
    /** Quantos painéis estão abertos sobre a câmera: enquanto houver um, o scanner espera. */
    private final AtomicInteger holds = new AtomicInteger();
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);

    /**
     * Relógio do scanner: só anda enquanto quadros são analisados. Uma pausa, um painel aberto ou o app em
     * segundo plano não fazem a carta "sair" da câmera nem uma leitura vencer.
     */
    private double clock;
    private double lastFrame, lastScan;
    private int failures;
    private Bitmap frame, work;
    private int[] pixels = new int[0];
    /** Área do quadro que aparece na tela e quanto girá-la para ficar em pé. */
    private int[] crop;
    private int rotation;
    private float[] outline;

    /** A pergunta só é refeita quando a carta ou a coleção muda: ela pode ter dezenas de respostas. */
    private EntryRules.Question question;
    private ScanEngine.Last askedAbout;
    private long askedAt = -1;

    FrameAnalyzer(ScanEngine engine, CollectionStore store, FrameScanner scanner) {
        this.engine = engine;
        this.store = store;
        this.scanner = scanner;
        ocr = recognizer();
    }

    private static TextRecognizer recognizer() {
        try {
            TextRecognizer r = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            // A primeira leitura carrega o modelo e demora: melhor que não seja a da primeira carta.
            r.process(InputImage.fromBitmap(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888), 0));
            return r;
        } catch (RuntimeException | LinkageError e) {
            Log.e(App.TAG, "leitor de texto", e); // sem ele o app ainda reconhece pela arte, e avisa
            return null;
        }
    }

    LiveData<Snapshot> snapshots() {
        return snapshots;
    }

    /** Faz o scanner esperar (true) ou o libera (false). Cada pedido precisa ser desfeito. */
    void hold(boolean on) {
        holds.addAndGet(on ? 1 : -1);
    }

    /** Roda a ação na thread do scanner e atualiza a tela. */
    void act(Action action) {
        App.get().worker.execute(() -> {
            try {
                action.run(engine, clock);
            } catch (Exception e) {
                Log.e(App.TAG, "ação", e);
                engine.flash("Não deu certo: " + Ui.reason(e), clock);
            }
            if (engine.paused) outline = null;
            publish("");
        });
    }

    /** O que aconteceu nas últimas leituras. Chamar na thread do scanner. */
    List<String> journal() {
        return engine.journal();
    }

    // ------------------------------------------------------------------ um quadro

    @Override
    public void analyze(@NonNull ImageProxy image) {
        try {
            if (!take(image)) return;
            int w = crop[2], h = crop[3];
            boolean lying = rotation == 90 || rotation == 270;
            scan(lying ? h : w, lying ? w : h);
            failures = 0;
            publish("");
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.e(App.TAG, "quadro", e);
            engine.log("quadro falhou: " + e);
            if (++failures >= MAX_FAILURES) publish("Não consigo analisar a imagem da câmera: " + Ui.reason(e));
        }
    }

    /** Copia o quadro e devolve a imagem à câmera. false = este quadro não será analisado. */
    private boolean take(ImageProxy image) {
        try (ImageProxy i = image) {
            double real = SystemClock.elapsedRealtime() / 1000.0, step = Math.min(real - lastFrame, 1);
            lastFrame = real;
            if (holds.get() > 0 || engine.paused) return false;
            clock += step;
            if (engine.idle(clock, REST) && real - lastScan < REST_STEP) return false;
            lastScan = real;
            Rect r = i.getCropRect();
            crop = new int[]{r.left, r.top, r.width(), r.height()};
            rotation = i.getImageInfo().getRotationDegrees();
            frame = copy(i);
            return true;
        }
    }

    /** O quadro num Bitmap reaproveitado, sem recorte nem giro. */
    private Bitmap copy(ImageProxy image) {
        ImageProxy.PlaneProxy p = image.getPlanes()[0];
        int w = p.getRowStride() / 4, h = image.getHeight(); // a linha pode ter uma sobra à direita
        ByteBuffer b = p.getBuffer();
        b.rewind();
        if (p.getPixelStride() != 4 || b.remaining() < w * h * 4) return image.toBitmap();
        Bitmap out = frame != null && frame.getWidth() == w && frame.getHeight() == h && frame.isMutable() ? frame
                : Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.copyPixelsFromBuffer(b);
        return out;
    }

    /** w x h: o quadro em pé. */
    private void scan(int w, int h) {
        float[] r = CardLocator.workRegion(w, h);
        int ww = Math.round((r[2] - r[0]) * r[4]), wh = Math.round((r[3] - r[1]) * r[4]);
        work = cut(CardLocator.quadOf(r), ww, wh, work);
        if (pixels.length != ww * wh) pixels = new int[ww * wh];
        work.getPixels(pixels, 0, ww, 0, 0, ww, wh);
        outline = scanner.scan(CardHasher.grayOf(pixels), ww, wh, w, h, this, this, clock);
    }

    /** O trecho quad do quadro em pé, endireitado, numa imagem w x h (into, se servir). */
    private Bitmap cut(float[] quad, int w, int h, Bitmap into) {
        Matrix m = new Matrix();
        m.setPolyToPoly(CardLocator.toSensor(quad, crop, rotation), 0, new float[]{0, 0, w, 0, w, h, 0, h}, 0, 4);
        Bitmap out = into != null && into.getWidth() == w && into.getHeight() == h ? into
                : Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(frame, m, smooth);
        return out;
    }

    @Override
    public Object photo(float[] card) {
        return cut(card, PHOTO_W, PHOTO_H, null);
    }

    @Override
    public List<CardText.Line> read(TextRegion region) throws Exception {
        if (ocr == null) throw new IllegalStateException("o ML Kit não abriu");
        int w = region.width, h = region.height;
        Bitmap part = cut(region.quad, w, h, null);
        if (region.enhanced()) {
            int[] px = new int[w * h];
            part.getPixels(px, 0, w, 0, 0, w, h);
            region.enhance(px);
            part.setPixels(px, 0, w, 0, 0, w, h);
        }
        Text text = Tasks.await(ocr.process(InputImage.fromBitmap(part, 0)), 3, TimeUnit.SECONDS);
        List<CardText.Line> out = new ArrayList<>();
        for (Text.TextBlock block : text.getTextBlocks())
            for (Text.Line line : block.getLines()) {
                List<String> words = new ArrayList<>();
                for (Text.Element e : line.getElements()) words.add(e.getText());
                Rect box = line.getBoundingBox();
                out.add(new CardText.Line(line.getText(), words, box == null ? 0.5f : box.exactCenterY() / h));
            }
        return out;
    }

    // ------------------------------------------------------------------ a tela

    private void publish(String problem) {
        Snapshot s = new Snapshot();
        ScanEngine.Status status = engine.status(clock);
        s.status = status.text;
        s.tone = status.tone;
        s.trouble = engine.difficulty(clock);
        s.message = engine.message(clock);
        s.error = problem.isEmpty() ? engine.error() : problem;
        s.reading = engine.state() == ScanEngine.State.LENDO;
        s.paused = engine.paused;
        s.canUndo = store.lastOfSession() != null;
        s.awake = !engine.paused && !engine.idle(clock, SLEEP);
        s.guesses = engine.guesses();
        s.saves = engine.saves();
        s.size = store.size();
        s.pending = store.pending();
        s.outline = outline;
        ScanEngine.Last last = engine.last();
        s.last = last == null ? null : store.get(last.entry.id);
        if (s.last != null) {
            s.photo = (Bitmap) last.image;
            if (s.last.sameData(last.entry)) s.notes = last.notes; // depois de corrigida, já não valem
            if (last != askedAbout || store.revision() != askedAt) {
                question = engine.question();
                askedAbout = last;
                askedAt = store.revision();
            }
            s.question = question;
        }
        snapshots.postValue(s);
    }
}
