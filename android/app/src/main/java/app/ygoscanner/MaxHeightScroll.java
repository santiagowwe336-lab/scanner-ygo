package app.ygoscanner;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

/** Cresce com o conteúdo até uma altura máxima, e daí em diante rola. */
public final class MaxHeightScroll extends ScrollView {
    private int max = Integer.MAX_VALUE;

    public MaxHeightScroll(Context c, AttributeSet a) {
        super(c, a);
    }

    void setMaxHeight(int pixels) {
        if (pixels == max) return;
        max = pixels;
        requestLayout();
    }

    @Override
    protected void onMeasure(int width, int height) {
        int mode = MeasureSpec.getMode(height), size = MeasureSpec.getSize(height);
        if (mode == MeasureSpec.UNSPECIFIED) height = MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST);
        else if (mode == MeasureSpec.AT_MOST) height = MeasureSpec.makeMeasureSpec(Math.min(max, size), MeasureSpec.AT_MOST);
        super.onMeasure(width, height);
    }
}
