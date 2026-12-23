package app.ygoscanner;

import android.util.Log;
import android.util.Size;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CameraState;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.core.TorchState;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.core.ZoomState;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Observer;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.concurrent.TimeUnit;

/**
 * A câmera do scanner: a prévia na tela e os quadros para a análise, com lanterna, zoom e foco por toque.
 * Abre e fecha sozinha com a tela.
 */
final class CameraSession {

    interface Listener {
        /** A câmera abriu, ou mudou a lanterna ou o zoom. */
        void onCamera();

        /** A câmera não abriu. */
        void onCameraError(String message);
    }

    /** De mais longe, com zoom, focam os celulares que não conseguem focar de perto. */
    private static final float[] ZOOMS = {1, 1.5f, 2};

    private final AppCompatActivity screen;
    private final PreviewView view;
    private final Listener listener;
    private final ImageAnalysis.Analyzer analyzer;
    private final Observer<CameraState> onState = this::onState;
    private final Observer<Object> onChange;

    private ProcessCameraProvider provider;
    private Camera camera;
    private boolean open;
    /** Como a pessoa deixou: a câmera esquece os dois toda vez que fecha. */
    private boolean torch;
    private float zoom;

    CameraSession(AppCompatActivity screen, PreviewView view, ImageAnalysis.Analyzer analyzer, Listener listener) {
        this.screen = screen;
        this.view = view;
        this.analyzer = analyzer;
        this.listener = listener;
        onChange = x -> {
            if (open) listener.onCamera(); // ao falhar, ela também zera o zoom e a lanterna, e isso não é ter aberto
        };
        zoom = App.get().prefs().getFloat(App.ZOOM, 1);
        // O recorte analisado é o que aparece na tela: se a área dela muda, a câmera precisa saber.
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) v.post(this::bind);
        });
    }

    /** Abre a câmera, que depois disso acompanha a tela. Precisa da permissão. */
    void start() {
        if (camera != null) return;
        ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(screen);
        f.addListener(() -> {
            try {
                provider = f.get();
                bind();
            } catch (Exception e) {
                fail(e);
            }
        }, ContextCompat.getMainExecutor(screen));
    }

    /** Depois de um erro, tenta tudo de novo. */
    void restart() {
        if (provider != null) provider.unbindAll();
        camera = null;
        start();
    }

    private void bind() {
        if (provider == null || screen.isDestroyed() || view.getWidth() == 0 || view.getHeight() == 0) return;
        ViewPort port = view.getViewPort();
        if (port == null) return; // ainda sem tela: o próximo layout chama de novo
        ResolutionSelector size = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(new ResolutionStrategy(new Size(1920, 1080),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build();
        Preview preview = new Preview.Builder().setResolutionSelector(size).build();
        preview.setSurfaceProvider(view.getSurfaceProvider());
        ImageAnalysis analysis = new ImageAnalysis.Builder()
                .setResolutionSelector(size)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build();
        analysis.setAnalyzer(App.get().worker, analyzer);
        try {
            CameraSelector which = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                    ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
            provider.unbindAll();
            camera = provider.bindToLifecycle(screen, which,
                    new UseCaseGroup.Builder().setViewPort(port).addUseCase(preview).addUseCase(analysis).build());
            camera.getCameraInfo().getCameraState().observe(screen, onState);
            camera.getCameraInfo().getTorchState().observe(screen, onChange);
            camera.getCameraInfo().getZoomState().observe(screen, onChange);
            restore(); // se ela já estava aberta, pode não haver outro aviso de que abriu
        } catch (Exception e) {
            fail(e);
        }
    }

    private void fail(Exception e) {
        Log.e(App.TAG, "câmera", e);
        camera = null;
        listener.onCameraError(screen.getString(R.string.camera_failed, Ui.reason(e)));
    }

    private void onState(@NonNull CameraState s) {
        boolean opened = s.getType() == CameraState.Type.OPEN;
        if (opened && !open) restore();
        open = opened;
        if (s.getError() != null) {
            Log.w(App.TAG, "câmera: " + s, s.getError().getCause());
            listener.onCameraError(screen.getString(explain(s.getError().getCode()), s.getError().getCode()));
        } else if (opened) listener.onCamera();
    }

    private void restore() {
        setZoom(zoom);
        if (torch) setTorch(true);
    }

    @StringRes
    private static int explain(int code) {
        switch (code) {
            case CameraState.ERROR_CAMERA_IN_USE:
            case CameraState.ERROR_MAX_CAMERAS_IN_USE:
                return R.string.camera_in_use;
            case CameraState.ERROR_CAMERA_DISABLED:
                return R.string.camera_disabled;
            case CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED:
                return R.string.camera_do_not_disturb;
            default:
                return R.string.camera_error;
        }
    }

    // ------------------------------------------------------------------ controles

    boolean hasTorch() {
        return camera != null && camera.getCameraInfo().hasFlashUnit();
    }

    boolean torchOn() {
        Integer s = camera == null ? null : camera.getCameraInfo().getTorchState().getValue();
        return s != null && s == TorchState.ON;
    }

    void setTorch(boolean on) {
        torch = on;
        if (hasTorch()) camera.getCameraControl().enableTorch(on);
    }

    boolean hasZoom() {
        return maxZoom() >= ZOOMS[1];
    }

    private float maxZoom() {
        ZoomState z = camera == null ? null : camera.getCameraInfo().getZoomState().getValue();
        return z == null ? 1 : z.getMaxZoomRatio();
    }

    /** O zoom em uso. */
    float zoom() {
        return Math.min(zoom, Math.max(1, maxZoom()));
    }

    /** Passa ao próximo zoom, e do último ao primeiro. */
    void nextZoom() {
        float next = ZOOMS[0];
        for (int i = ZOOMS.length - 1; i > 0; i--) if (ZOOMS[i] > zoom() + 0.01f && ZOOMS[i] <= maxZoom()) next = ZOOMS[i];
        App.get().prefs().edit().putFloat(App.ZOOM, next).apply();
        setZoom(next);
        listener.onCamera();
    }

    private void setZoom(float z) {
        zoom = z;
        if (camera != null) camera.getCameraControl().setZoomRatio(zoom());
    }

    /** Foca e mede a luz nesse ponto da prévia. */
    void focus(float x, float y) {
        if (camera == null) return;
        camera.getCameraControl().startFocusAndMetering(new FocusMeteringAction.Builder(view.getMeteringPointFactory().createPoint(x, y))
                .setAutoCancelDuration(4, TimeUnit.SECONDS).build());
    }
}
