package app.ygoscanner;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.FutureTask;

import app.ygoscanner.core.ArtMatcher;
import app.ygoscanner.core.CardText;
import app.ygoscanner.core.Catalog;
import app.ygoscanner.core.CodeReader;
import app.ygoscanner.core.CollectionStore;
import app.ygoscanner.core.EntryRules;
import app.ygoscanner.core.FrameScanner;
import app.ygoscanner.core.LanguageModel;
import app.ygoscanner.core.LearnedArts;
import app.ygoscanner.core.NameIndex;
import app.ygoscanner.core.PriceBook;
import app.ygoscanner.core.ScanEngine;

/** A base de cartas, a coleção e o scanner: carregados uma vez e usados por todas as telas. */
final class Library {
    final Catalog catalog;
    final NameIndex names;
    final EntryRules rules;
    final CollectionStore store;
    final LearnedArts learned;
    final FrameAnalyzer analyzer;
    final Prices prices;
    /** Data em que a base foi gerada: "23/12/2026". */
    final String baseDate;
    /** Edições que ganharam raridades nesta versão da base. */
    final Set<String> revised;
    /** Nome que recebeu o arquivo da coleção que não deu para ler; null se não houve problema. */
    final String setAside;
    /** A pessoa já foi avisada disso. */
    boolean told;

    private Library(Context c) throws Exception {
        AssetManager assets = c.getAssets();
        try (InputStream sets = assets.open("sets.tsv"); InputStream rarities = assets.open("rarities.txt");
             InputStream cards = assets.open("cards.tsv"); InputStream hashes = assets.open("hashes.bin")) {
            catalog = Catalog.load(sets, rarities, cards, hashes);
        }
        FutureTask<NameIndex> indexing = new FutureTask<>(() -> new NameIndex(catalog));
        new Thread(indexing, "nomes").start();
        CodeReader.Index codes = new CodeReader.Index(catalog);
        LanguageModel model;
        try (InputStream in = assets.open("language.tsv")) {
            model = new LanguageModel(in);
        }
        baseDate = lines(assets, "info.txt").get(0);
        revised = new HashSet<>(lines(assets, "revised.txt"));

        File dir = c.getExternalFilesDir(null); // Android/data/app.ygoscanner/files
        if (dir == null) dir = c.getFilesDir();
        CollectionStore opened;
        String moved = null;
        try {
            opened = new CollectionStore(dir);
        } catch (IOException e) {
            // Não dá para ler a planilha: ela é posta de lado, nunca apagada, e outra começa vazia.
            Log.e(App.TAG, "coleção", e);
            moved = "colecao_danificada_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".csv";
            Files.move(new File(dir, "colecao.csv").toPath(), new File(dir, moved).toPath());
            opened = new CollectionStore(dir);
        }
        store = opened;
        setAside = moved;

        rules = new EntryRules(catalog, codes);
        rules.commonest = App.get().prefs().getBoolean(App.COMMONEST, false);
        try {
            store.update(rules.refreshed(store.entries()));
        } catch (IOException e) {
            Log.e(App.TAG, "atualizar a coleção", e); // já vale na tela; a próxima mudança grava de novo
        }
        ArtMatcher matcher = new ArtMatcher(catalog);
        learned = new LearnedArts(new File(dir, "artes_aprendidas.tsv"), catalog, matcher);
        names = indexing.get();
        ScanEngine engine = new ScanEngine(catalog, store, rules, learned);
        CardText.Reader reader = new CardText.Reader(catalog, codes, names, model);
        analyzer = new FrameAnalyzer(engine, store, new FrameScanner(matcher, reader, engine));
        App app = App.get();
        prices = new Prices(new PriceBook(new File(c.getFilesDir(), "precos.tsv"), rules, System.currentTimeMillis()), store,
                app.web, app.prefs().getBoolean(App.PRICES, true), app.mypKey());
    }

    /** Leva alguns segundos: chamar fora da thread da tela. */
    static Library load(Context c) throws Exception {
        return new Library(c);
    }

    private static List<String> lines(AssetManager assets, String name) throws IOException {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(assets.open(name), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) if (!line.isEmpty()) out.add(line);
        }
        return out;
    }
}
