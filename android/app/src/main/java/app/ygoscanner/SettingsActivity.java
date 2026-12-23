package app.ygoscanner;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.NumberFormat;
import java.util.List;

import app.ygoscanner.core.Pace;
import app.ygoscanner.databinding.ActivitySettingsBinding;
import app.ygoscanner.databinding.DialogKeyBinding;

/** Ajustes, relatório de leitura e informações do app. */
public final class SettingsActivity extends AppCompatActivity {
    private ActivitySettingsBinding ui;
    private Feedback feedback;
    private Library library;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.edgeToEdge(this);
        ui = ActivitySettingsBinding.inflate(getLayoutInflater());
        setContentView(ui.getRoot());
        Ui.avoidBars(ui.root, Ui.SIDES);
        Ui.avoidBars(ui.bar, Ui.TOP);
        Ui.avoidBars(ui.content, Ui.BOTTOM);
        ui.toolbar.setNavigationOnClickListener(v -> finish());
        feedback = new Feedback(this);

        SharedPreferences prefs = App.get().prefs();
        ui.sound.setChecked(prefs.getBoolean(App.SOUND, true));
        ui.vibrate.setChecked(Feedback.vibrates(prefs));
        ui.sound.setOnClickListener(v -> {
            prefs.edit().putBoolean(App.SOUND, ui.sound.isChecked()).putBoolean(App.VIBRATE, ui.vibrate.isChecked()).apply();
            if (ui.sound.isChecked()) feedback.saved(false);
        });
        ui.vibrate.setOnClickListener(v -> {
            prefs.edit().putBoolean(App.VIBRATE, ui.vibrate.isChecked()).apply();
            if (ui.vibrate.isChecked()) feedback.saved(false);
        });
        ui.rarityRule.check(prefs.getBoolean(App.COMMONEST, false) ? R.id.rarity_common : R.id.rarity_ask);
        ui.rarityRule.setOnCheckedChangeListener((g, id) -> {
            boolean commonest = id == R.id.rarity_common;
            prefs.edit().putBoolean(App.COMMONEST, commonest).apply();
            if (library != null) library.rules.commonest = commonest;
        });
        ui.prices.setChecked(prefs.getBoolean(App.PRICES, true));
        ui.prices.setOnClickListener(v -> {
            prefs.edit().putBoolean(App.PRICES, ui.prices.isChecked()).apply();
            if (library != null) library.prices.turn(ui.prices.isChecked());
            key(null);
        });
        ui.keyType.setOnClickListener(v -> typeKey());
        ui.keyAsk.setOnClickListener(v -> Ui.open(this, Myp.KEY_PAGE));
        key(null);
        ui.forget.setOnClickListener(v -> forget());
        ui.shareJournal.setOnClickListener(v -> shareJournal());
        App.get().loaded().observe(this, l -> {
            library = l == null ? null : l.library;
            bind();
            if (library != null) library.prices.states().observe(this, this::key);
        });
        App.get().load();
    }

    private void bind() {
        int learned = library == null ? 0 : library.learned.size();
        ui.learnedCount.setText(learned == 0 ? getString(R.string.learned_none) : getResources().getQuantityString(R.plurals.learned_count, learned, learned));
        ui.forget.setVisibility(learned == 0 ? View.GONE : View.VISIBLE);
        ui.shareJournal.setEnabled(library != null);
        String version = getString(R.string.about_app, App.get().version());
        ui.aboutBase.setText(library == null ? version : version + "\n" + getString(R.string.about_base, library.baseDate,
                NumberFormat.getInstance().format(library.catalog.cards.size()), NumberFormat.getInstance().format(library.catalog.arts)));
    }

    // ------------------------------------------------------------------ chave de acesso ao MYP Cards

    /** Se há uma chave e se ela vale. s: da última busca; null se não houve ou se ela está desligada. */
    private void key(Prices.State s) {
        boolean has = !App.get().mypKey().isEmpty();
        Boolean accepted = s == null ? null : s.keyAccepted;
        ui.keyBox.setVisibility(ui.prices.isChecked() ? View.VISIBLE : View.GONE);
        Ui.text(ui.keyStatus, !has ? getString(R.string.key_none, Pace.FREE, Myp.KEYED) : accepted == null ? getString(R.string.key_saved)
                : accepted ? getString(R.string.key_accepted, s.limit) : getString(R.string.key_rejected));
        ui.keyStatus.setTextColor(getColor(has && Boolean.FALSE.equals(accepted) ? R.color.warn : R.color.muted));
        ui.keyType.setText(has ? R.string.key_change : R.string.key_type);
        ui.keyAsk.setVisibility(has ? View.GONE : View.VISIBLE);
    }

    private void typeKey() {
        DialogKeyBinding d = DialogKeyBinding.inflate(getLayoutInflater());
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this).setTitle(R.string.key).setView(d.getRoot())
                .setPositiveButton(R.string.save, null).setNegativeButton(R.string.cancel, null);
        if (!App.get().mypKey().isEmpty()) b.setNeutralButton(R.string.key_remove, (x, w) -> use(""));
        AlertDialog dialog = b.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> { // assim uma chave errada não fecha a janela
            String key = String.valueOf(d.typed.getText()).trim();
            if (key.matches("[!-~]{8,}")) {
                use(key);
                dialog.dismiss();
            } else d.box.setError(getString(R.string.key_invalid));
        });
    }

    private void use(String key) {
        App.get().setMypKey(key);
        if (library != null) library.prices.use(key);
        key(null);
    }

    // ------------------------------------------------------------------ artes e relatório

    private void forget() {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.forget).setMessage(R.string.forget_text)
                .setPositiveButton(R.string.forget_go, (d, w) -> App.run(this, () -> {
                    library.learned.clear();
                    return true;
                }, x -> bind(), e -> toast(getString(R.string.failed, Ui.reason(e)))))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void shareJournal() {
        App.run(this, () -> library.analyzer.journal(), (List<String> lines) -> {
            if (lines.isEmpty()) {
                toast(getString(R.string.no_journal));
                return;
            }
            String head = getString(R.string.app_name) + " " + App.get().version() + ", base de " + library.baseDate + ", "
                    + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE;
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, head + "\n\n" + String.join("\n", lines)), null));
        }, e -> toast(getString(R.string.failed, Ui.reason(e))));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        feedback.release();
    }
}
