package app.ygoscanner;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** O que vale para todas as telas: a base carregada, a thread do scanner e as preferências. */
public final class App extends Application {
    static final String TAG = "ScannerYGO";

    /** Preferências. */
    static final String SOUND = "sound", VIBRATE = "vibrate", COMMONEST = "commonest", ZOOM = "zoom", SORT = "sort",
            REVIEWED = "reviewed", PRICES = "prices";
    private static final String KEY = "key";

    /** O fim da carga: a base, ou por que ela não abriu. */
    static final class Loaded {
        final Library library;
        final String error;

        Loaded(Library library, String error) {
            this.library = library;
            this.error = error;
        }
    }

    private static App app;

    /** A única thread que mexe no scanner e na coleção: quadros da câmera, buscas e gravações passam por ela. */
    final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "scanner"));
    /** Muda a cada vez que o app é aberto do zero. Os ids das cartas só valem enquanto ele é o mesmo. */
    final long session = System.nanoTime();
    private final MutableLiveData<Loaded> loaded = new MutableLiveData<>();
    private boolean loading;
    /** Por onde os preços vêm da internet. */
    Myp.Web web;

    static App get() {
        return app;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        app = this;
        web = Myp.internet(this, version());
    }

    String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "?"; // não acontece: é o próprio app
        }
    }

    SharedPreferences prefs() {
        return getSharedPreferences("scanner", MODE_PRIVATE);
    }

    /** Só a chave de acesso ao MYP Cards. É um segredo da pessoa: este arquivo fica fora das cópias de segurança. */
    private SharedPreferences secrets() {
        return getSharedPreferences("myp", MODE_PRIVATE);
    }

    /** A chave de acesso ao MYP Cards, ou "". */
    String mypKey() {
        return secrets().getString(KEY, "");
    }

    void setMypKey(String key) {
        secrets().edit().putString(KEY, key).apply();
    }

    /** null enquanto carrega. */
    LiveData<Loaded> loaded() {
        return loaded;
    }

    /** A base, ou null se ainda não carregou. */
    @MainThread
    Library library() {
        Loaded l = loaded.getValue();
        return l == null ? null : l.library;
    }

    /** Carrega a base, se já não foi carregada. */
    @MainThread
    void load() {
        if (loading || library() != null) return;
        loading = true;
        loaded.setValue(null);
        worker.execute(() -> {
            Loaded result;
            try {
                result = new Loaded(Library.load(this), null);
            } catch (Exception | OutOfMemoryError e) {
                Log.e(TAG, "base", e);
                result = new Loaded(null, Ui.reason(e));
            }
            deliver(result);
        });
    }

    private void deliver(Loaded result) {
        ContextCompat.getMainExecutor(this).execute(() -> {
            loading = false;
            loaded.setValue(result);
        });
    }

    /** Faz job na thread do scanner e entrega o resultado à tela, se ela ainda estiver aberta. */
    static <T> void run(Activity screen, Callable<T> job, Consumer<T> done, Consumer<Exception> failed) {
        Executor main = ContextCompat.getMainExecutor(screen);
        get().worker.execute(() -> {
            try {
                T result = job.call();
                main.execute(() -> {
                    if (!screen.isDestroyed()) done.accept(result);
                });
            } catch (Exception e) {
                Log.e(TAG, "trabalho", e);
                main.execute(() -> {
                    if (!screen.isDestroyed()) failed.accept(e);
                });
            }
        });
    }
}
