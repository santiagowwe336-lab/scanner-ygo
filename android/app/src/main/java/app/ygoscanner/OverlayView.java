package app.ygoscanner;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import app.ygoscanner.core.CardLocator;
import app.ygoscanner.core.ScanEngine;

/** Sobre a câmera: a moldura, com a cor do estado do scanner, o contorno da carta achada e o anel do foco. */
public final class OverlayView extends View {
    /** Raio dos cantos de uma carta, em relação à largura dela. */
    private static final float ROUND = 0.035f;

    private final Paint shade = new Paint(), line = stroke(1.5f), corner = stroke(5), found = stroke(2), ring = stroke(2);
    private final Path path = new Path(), corners = new Path();
    private final RectF guide = new RectF();
    private int color = colorOf(ScanEngine.Tone.NEUTRO);
    private float[] outline;
    private float focusX, focusY, focus;
    private ValueAnimator focusing;

    public OverlayView(Context c, AttributeSet a) {
        super(c, a);
        shade.setColor(0x73000000);
        corner.setStrokeCap(Paint.Cap.ROUND);
        corner.setStrokeJoin(Paint.Join.ROUND);
        found.setColor(0xCC66BB6A);
        ring.setColor(0xFFFFFFFF);
    }

    private Paint stroke(float dp) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(dp));
        return p;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private static int colorOf(ScanEngine.Tone t) {
        switch (t) {
            case AZUL: return 0xFF4FC3F7;
            case AMBAR: return 0xFFFFB300;
            case VERDE: return 0xFF66BB6A;
            case CINZA: return 0xFF8E8E8E;
            case VERMELHO: return 0xFFFF6B5E;
            default: return 0xFFFFFFFF;
        }
    }

    /** outline: o contorno da carta em frações da área da câmera, ou null. */
    void show(ScanEngine.Tone tone, float[] outline) {
        int c = colorOf(tone);
        if (c == color && outline == this.outline) return;
        color = c;
        this.outline = outline;
        invalidate();
    }

    /** Um anel no ponto em que a câmera vai focar. */
    void focusAt(float x, float y) {
        if (focusing != null) focusing.cancel();
        focusX = x;
        focusY = y;
        focusing = ValueAnimator.ofFloat(1, 0);
        focusing.setDuration(700);
        focusing.addUpdateListener(a -> {
            focus = (float) a.getAnimatedValue();
            invalidate();
        });
        focusing.start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        float[] g = CardLocator.guide(w, h);
        guide.set(g[0], g[1], g[2], g[3]);
        float r = guide.width() * ROUND, side = guide.width() * 0.12f;
        corners.reset();
        for (int i = 0; i < 4; i++) {
            boolean right = i % 2 == 1, bottom = i / 2 == 1;
            float x = right ? guide.right : guide.left, y = bottom ? guide.bottom : guide.top;
            float dx = right ? -1 : 1, dy = bottom ? -1 : 1;
            corners.moveTo(x, y + dy * side);
            corners.lineTo(x, y + dy * r);
            corners.quadTo(x, y, x + dx * r, y);
            corners.lineTo(x + dx * side, y);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        float r = guide.width() * ROUND;
        path.reset();
        path.setFillType(Path.FillType.EVEN_ODD);
        path.addRect(0, 0, w, h, Path.Direction.CW);
        path.addRoundRect(guide, r, r, Path.Direction.CW);
        canvas.drawPath(path, shade);
        line.setColor(color & 0x00FFFFFF | 0x80000000);
        canvas.drawRoundRect(guide, r, r, line);
        corner.setColor(color);
        canvas.drawPath(corners, corner);
        if (outline != null) {
            path.reset();
            path.moveTo(outline[0] * w, outline[1] * h);
            for (int i = 2; i < 8; i += 2) path.lineTo(outline[i] * w, outline[i + 1] * h);
            path.close();
            canvas.drawPath(path, found);
        }
        if (focus > 0) {
            ring.setAlpha(Math.round(255 * Math.min(1, 2 * focus)));
            canvas.drawCircle(focusX, focusY, dp(28 + 10 * focus), ring);
        }
    }
}
