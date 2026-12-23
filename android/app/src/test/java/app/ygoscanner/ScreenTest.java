package app.ygoscanner;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.junit.After;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;

import app.ygoscanner.core.Entry;

/**
 * Abre as telas de verdade no PC (Robolectric), com a base que vai no app, e mexe nelas como uma pessoa:
 * pelo que está escrito. Com -Pshots=pasta, os testes também salvam fotos das telas.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = "pt-rBR-w360dp-h800dp-xhdpi")
public abstract class ScreenTest {
    Library library;
    final FakeMyp myp = new FakeMyp();

    @Before
    public void freshStart() throws Exception {
        App.get().web = myp;
        // A fila dos avisos do rodapé é uma só para o processo, e pode ter ficado um da tela do teste anterior.
        ReflectionHelpers.setStaticField(Class.forName("com.google.android.material.snackbar.SnackbarManager"), "snackbarManager", null);
    }

    @After
    public void stopPrices() {
        if (App.get().library() != null) App.get().library().prices.turn(false);
        myp.turns.release(1000);
    }

    /** A pasta da coleção: o teste pode pôr algo nela antes de {@link #load}. */
    static File folder() {
        return RuntimeEnvironment.getApplication().getExternalFilesDir(null);
    }

    /** Carrega a base, como o app faz ao abrir. */
    void load() throws Exception {
        App.get().load();
        until("a base carregar", () -> App.get().loaded().getValue() != null);
        library = App.get().library();
        assertNotNull(App.get().loaded().getValue().error, library);
    }

    /** Um preço que o app já tinha guardado, de tantos milissegundos atrás. offer: "PT\tCommon\t700". Antes de {@link #load}. */
    static void savePrice(String name, long age, String code, String offer) throws Exception {
        long when = System.currentTimeMillis() - age;
        String s = "?\t" + when + "\t" + name + "\n=\tyugioh_" + code + "\tX\tx\t" + name
                + "\thttps://mypcards.com/yugioh/produto/" + FakeMyp.id(code) + "/" + code + "\t0\t\n" + offer + "\n.\n"
                + "?\t" + when + "\tproduto/" + FakeMyp.id(code) + "\n=\t\t\t\t\t\t0\t\n" + offer + "\n.\n";
        File f = new File(RuntimeEnvironment.getApplication().getFilesDir(), "precos.tsv");
        Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    // ------------------------------------------------------------------ esperar

    /** Espera a thread do scanner terminar o que tem para fazer, e a tela mostrar. */
    static void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            App.get().worker.submit(() -> {}).get();
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    static void until(String what, Callable<Boolean> done) throws Exception {
        for (int i = 0; i < 2000; i++) {
            shadowOf(Looper.getMainLooper()).idle();
            if (done.call()) return;
            Thread.sleep(10);
            pass(10); // o relógio do Android só anda se mandarem
        }
        throw new AssertionError("esperei demais por: " + what + "\n" + texts());
    }

    static void pass(long millis) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(millis));
    }

    // ------------------------------------------------------------------ olhar e tocar

    /** As janelas abertas, da mais à frente para a mais atrás. */
    private static List<View> windows() {
        List<View> out = new ArrayList<>(WindowInspector.getGlobalWindowViews());
        Collections.reverse(out);
        return out;
    }

    /** O elemento à vista com exatamente este texto, na janela mais à frente que o tiver; null se não há. */
    static View find(String text) {
        for (View w : windows()) {
            View v = find(w, text);
            if (v != null) return v;
        }
        return null;
    }

    private static View find(View v, String text) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                View x = find(((ViewGroup) v).getChildAt(i), text);
                if (x != null) return x;
            }
        return null;
    }

    static boolean sees(String text) {
        return find(text) != null;
    }

    static void assertSees(String text) {
        assertTrue("não está na tela: " + text + "\n" + texts(), sees(text));
    }

    /** Tudo o que está escrito nas janelas abertas, para as mensagens de erro. */
    static String texts() {
        StringBuilder b = new StringBuilder("Na tela:");
        for (View w : windows()) texts(w, b.append("\n--"));
        return b.toString();
    }

    private static void texts(View v, StringBuilder b) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView && ((TextView) v).length() > 0) b.append("\n  ").append(((TextView) v).getText());
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) texts(((ViewGroup) v).getChildAt(i), b);
    }

    static void tap(String text) throws Exception {
        View v = find(text);
        if (v == null) throw new AssertionError("não achei para tocar: " + text + "\n" + texts());
        tap(v);
    }

    /** Toca no elemento ou no que o contém, como o Android faz. */
    static void tap(View v) throws Exception {
        for (View x = v; ; x = (View) x.getParent()) {
            if (x.getParent() instanceof AdapterView) {
                AdapterView<?> list = (AdapterView<?>) x.getParent();
                int i = list.getPositionForView(x);
                list.performItemClick(x, i, list.getItemIdAtPosition(i));
                break;
            }
            if (x.isClickable()) {
                assertTrue("está desativado: " + v, x.isEnabled());
                x.performClick();
                break;
            }
            if (!(x.getParent() instanceof View)) throw new AssertionError("nada acontece ao tocar em " + v);
        }
        settle();
    }

    /** Digita no campo da janela mais à frente. */
    static void type(String text) throws Exception {
        for (View w : windows()) {
            EditText f = field(w);
            if (f == null) continue;
            f.setText(text);
            f.setSelection(text.length());
            settle();
            return;
        }
        throw new AssertionError("não há onde digitar");
    }

    private static EditText field(View v) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof EditText) return (EditText) v;
        if (v instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                EditText f = field(((ViewGroup) v).getChildAt(i));
                if (f != null) return f;
            }
        return null;
    }

    // ------------------------------------------------------------------ cartas

    /** Só o nome da carta, como quando ela é posta na coleção pela busca. */
    Entry card(String name) {
        return new Entry(0, library.catalog.byName(name).get(0).name, "", "", "");
    }

    /** A linha dessa carta com esse código, como o scanner a montaria. */
    Entry card(String name, String code) {
        Entry e = library.rules.withCode(card(name), code).entry;
        assertTrue(code + " não é de " + name, !library.rules.editions(e).isEmpty());
        return e;
    }

    void assertRows(String... rows) {
        List<String> got = new ArrayList<>();
        for (Entry e : library.store.entries()) got.add(e.toString());
        org.junit.Assert.assertEquals(String.join("\n", rows), String.join("\n", got));
    }

    // ------------------------------------------------------------------ fotos

    /** As barras do sistema, que o Robolectric não tem. */
    static void bars(Activity a) {
        float dp = a.getResources().getDisplayMetrics().density;
        ViewCompat.dispatchApplyWindowInsets(a.getWindow().getDecorView(), new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, Math.round(28 * dp), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, Math.round(24 * dp))).build());
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Salva como PNG a tela e o que está aberto sobre ela, se pedirem com -Pshots=pasta. */
    static void shot(Activity a, String name) throws Exception {
        String dir = System.getProperty("shots");
        if (dir == null) return;
        View screen = a.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(screen.getWidth(), screen.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        List<View> all = new ArrayList<>(WindowInspector.getGlobalWindowViews());
        for (View w : all.subList(all.indexOf(screen), all.size())) {
            if (w != screen) canvas.drawColor(0x99000000);
            canvas.save();
            canvas.translate((screen.getWidth() - w.getWidth()) / 2f, (screen.getHeight() - w.getHeight()) / 2f);
            w.draw(canvas);
            canvas.restore();
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
