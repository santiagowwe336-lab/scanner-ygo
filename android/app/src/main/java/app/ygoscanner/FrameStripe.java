package app.ygoscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.ColorRes;

import app.ygoscanner.core.Catalog;

/**
 * Faixa com a cor da moldura da carta (monstro, magia, armadilha, Fusão...): diz o tipo dela de relance.
 * Nas de Pêndulo, a metade de baixo tem a cor das magias, como na carta impressa.
 */
public final class FrameStripe extends View {
    private final Paint upper = new Paint(Paint.ANTI_ALIAS_FLAG), lower = new Paint(Paint.ANTI_ALIAS_FLAG);

    public FrameStripe(Context c, AttributeSet a) {
        super(c, a);
        show(null);
    }

    /** card: null se a carta não está decidida. */
    void show(Catalog.Card card) {
        String type = card == null ? "" : card.frameType;
        upper.setColor(getContext().getColor(color(type)));
        lower.setColor(getContext().getColor(type.endsWith("_pendulum") ? R.color.frame_spell : color(type)));
        invalidate();
    }

    @ColorRes
    private static int color(String type) {
        switch (type.replace("_pendulum", "")) {
            case "normal": return R.color.frame_normal;
            case "effect": return R.color.frame_effect;
            case "ritual": return R.color.frame_ritual;
            case "fusion": return R.color.frame_fusion;
            case "synchro": return R.color.frame_synchro;
            case "xyz": return R.color.frame_xyz;
            case "link": return R.color.frame_link;
            case "spell": return R.color.frame_spell;
            case "trap": return R.color.frame_trap;
            case "token": return R.color.frame_token;
            case "skill": return R.color.frame_skill;
            default: return R.color.line;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight(), r = w / 2;
        canvas.save();
        canvas.clipRect(0, 0, w, h / 2);
        canvas.drawRoundRect(0, 0, w, h, r, r, upper);
        canvas.restore();
        canvas.save();
        canvas.clipRect(0, h / 2, w, h);
        canvas.drawRoundRect(0, 0, w, h, r, r, lower);
        canvas.restore();
    }
}
