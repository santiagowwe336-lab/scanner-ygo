package app.ygoscanner;

import android.app.Dialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import app.ygoscanner.core.Entry;

/** Painel que sobe da base da tela. Enquanto está aberto, o scanner espera. */
public abstract class Sheet extends BottomSheetDialogFragment {
    private static final String SESSION = "session", ENTRY = "entry", ID = "id";

    /** A base; null só se o painel é de uma sessão anterior do app, e aí ele se fecha. */
    Library library;

    static Bundle pack(Entry e) {
        Bundle b = new Bundle();
        b.putLong(ID, e.id);
        b.putStringArray(ENTRY, new String[]{e.name, e.language, e.edition, e.rarity});
        return b;
    }

    static Entry unpack(Bundle b) {
        String[] f = b.getStringArray(ENTRY);
        return new Entry(b.getLong(ID), f[0], f[1], f[2], f[3]);
    }

    /** Abre o painel, a não ser que ele já esteja aberto (um toque duplo). */
    static void open(FragmentManager fm, Sheet sheet, Bundle args) {
        String tag = sheet.getClass().getName();
        if (fm.isStateSaved() || fm.findFragmentByTag(tag) != null) return;
        args.putLong(SESSION, App.get().session);
        sheet.setArguments(args);
        sheet.showNow(fm, tag);
    }

    @Override
    public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        // Se o Android encerrou o app e o reabriu, os ids das cartas mudaram: editar a carta errada seria pior.
        if (requireArguments().getLong(SESSION) == App.get().session) library = App.get().library();
        if (library != null) return;
        setShowsDialog(false);
        dismissAllowingStateLoss();
    }

    /** Monta o painel. Só é chamado com a base carregada. */
    abstract View create(LayoutInflater inflater, @Nullable Bundle state);

    /** Ocupa quase a tela toda, em vez de só o que o conteúdo pede. */
    boolean tall() {
        return false;
    }

    /** Abre já com o teclado. */
    boolean keyboard() {
        return false;
    }

    @Nullable
    @Override
    public final View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent, @Nullable Bundle state) {
        return library == null ? null : create(inflater, state);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle state) {
        BottomSheetDialog d = (BottomSheetDialog) super.onCreateDialog(state);
        BottomSheetBehavior<?> b = d.getBehavior();
        b.setMaxHeight(Math.round(getResources().getDisplayMetrics().heightPixels * 0.92f));
        b.setSkipCollapsed(true);
        b.setState(BottomSheetBehavior.STATE_EXPANDED);
        if (d.getWindow() != null)
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | (keyboard()
                    ? WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE : WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN));
        return d;
    }

    @Override
    public void onStart() {
        super.onStart();
        if (library != null) library.analyzer.hold(true);
        View frame = getDialog() == null ? null : getDialog().findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (tall() && frame != null) {
            frame.getLayoutParams().height = ViewGroup.LayoutParams.MATCH_PARENT;
            frame.requestLayout();
        }
    }

    @Override
    public void onStop() {
        super.onStop();
        if (library != null) library.analyzer.hold(false);
    }
}
