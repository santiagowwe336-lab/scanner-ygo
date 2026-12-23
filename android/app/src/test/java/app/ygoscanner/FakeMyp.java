package app.ygoscanner;

import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;

/** Um MYP Cards de mentira, para os testes nunca irem à internet: responde o que foi combinado e anota as consultas. */
final class FakeMyp implements Myp.Web {
    static final String KEY = "chave-boa-123", SOURCE = " no MYP\u00A0Cards";

    private final Map<String, String> pages = new ConcurrentHashMap<>();
    /** O que foi consultado, na ordem: o nome da carta ou o código do MYP. */
    final List<String> asked = new CopyOnWriteArrayList<>();
    /** Os produtos de que se pediu o preço médio. */
    final List<String> averages = new CopyOnWriteArrayList<>();
    /** A chave que veio na última consulta. */
    volatile String key;
    volatile boolean online = true;
    /** Se não for 200, toda consulta recebe este erro. */
    volatile int status = 200;
    volatile int limit = 1_000_000;
    /** Quantas respostas podem sair; as outras esperam. */
    volatile Semaphore turns = new Semaphore(1_000_000);

    /** A resposta de uma consulta, em JSON. Sem uma, o MYP não tem a carta. */
    void answer(String question, String json) {
        pages.put(Myp.url(question), json);
    }

    void sells(String name, String... products) {
        answer(name, "{\"cards\":[" + String.join(",", products) + "]}");
    }

    /** O número de um produto no MYP. */
    static int id(String code) {
        return code.hashCode() & 0xFFFFFF;
    }

    /** O preço médio da única versão que o MYP informa deste produto. */
    void average(String code, String language, String rarity, String condition, String median) throws JSONException {
        JSONArray days = new JSONArray().put(new JSONObject().put("date", "2026-12-22").put("median", 9999))
                .put(new JSONObject().put("date", "2026-12-23").put("median", Double.parseDouble(median)));
        answer("produto/" + id(code), new JSONObject().put("internal_code", id(code)).put("points", days).put("version", new JSONObject()
                .put("foil_name", rarity).put("condition", condition).put("language_name", language)).toString());
    }

    /** Um produto como a API o descreve. offers: "Portuguese/Common/3.50". */
    static String product(String code, String set, String name, String... offers) throws JSONException {
        JSONArray prices = new JSONArray();
        for (String o : offers) {
            String[] f = o.split("/");
            prices.put(new JSONObject().put("language", f[0]).put("printing", f[1]).put("min_price", f[2]));
        }
        return new JSONObject().put("internal_code", 1).put("card_code", "yugioh_" + code).put("name_en", name).put("edition_en", set)
                .put("edition_code", "X").put("min_price", JSONObject.NULL).put("min_price_condition", JSONObject.NULL)
                .put("prices", prices).put("link", "https://mypcards.com/yugioh/produto/" + id(code) + "/" + code).toString();
    }

    /** Um produto que só tem cartas usadas à venda. */
    static String used(String code, String set, String name, String price, String condition) throws JSONException {
        return new JSONObject(product(code, set, name)).put("min_price", price).put("min_price_condition", condition).toString();
    }

    @Override
    public boolean online() {
        return online;
    }

    @Override
    public Myp.Reply get(String url, String key) {
        this.key = key;
        boolean average = url.endsWith("/historico");
        if (average) {
            averages.add(url);
            String page = pages.get(url);
            return status != 200 ? reply(status, "<html>", key) : page != null ? reply(200, page, key)
                    : reply(404, "{\"code\":\"product_not_found\"}", key);
        }
        String what = url.substring(url.lastIndexOf('/') + 1);
        boolean byName = url.contains("/carta/");
        asked.add(byName ? Uri.decode(what) : new String(Base64.decode(what, Base64.DEFAULT), StandardCharsets.UTF_8));
        turns.acquireUninterruptibly();
        String page = pages.get(url);
        if (status != 200) return reply(status, "<html>", key);
        if (page != null) return reply(200, page, key);
        return byName ? reply(200, "{\"cards\":[]}", key)
                : reply(404, "{\"error\":\"card_code not found.\",\"code\":\"card_not_found\",\"status\":404}", key);
    }

    private Myp.Reply reply(int status, String body, String key) {
        return new Myp.Reply(status, body, limit, limit - 1, key.equals(KEY));
    }

    // ------------------------------------------------------------------ preços para as cartas dos testes

    static final String ASH = "Ash Blossom & Joyous Spring", CHIRON = "Chiron the Mage", UTOPIA = "Number 39: Utopia",
            MIRROR = "Mirror Force", BLUE = "Blue-Eyes White Dragon";

    /** Chiron, um preço médio exato; Ash, por raridade; Mirror Force, original ou reimpressão; Utopia, só em inglês. */
    void stock() throws JSONException {
        String box = "Speed Duel GX: Duel Academy Box", raiders = "Metal Raiders";
        sells(CHIRON, product("sgx1-enc05", box, CHIRON, "Portuguese/Common/0.95", "English/Common/0.90"));
        average("sgx1-enc05", "Portuguese", "Common", "NM", "1.25");
        sells(ASH, product("ra01-en008", "25th Anniversary Rarity Collection", ASH, "Portuguese/Super Rare/11.00",
                "Portuguese/Ultra Rare/14.00", "Portuguese/Secret Rare/28.00", "English/Quarter Century Secret Rare/699.99",
                "Portuguese/Quarter Century Secret Rare/370.00", "Portuguese/Platinum Secret Rares/49.99",
                "Portuguese/Prismatic Collector’s Rare/50.00", "Portuguese/Prismatic Style Ultimate Rare/29.99"),
                product("macr-en036", "Maximum Crisis", ASH, "Portuguese/Secret Rare/60.00"));
        sells(MIRROR, product("mrd-en138", raiders, MIRROR, "English/Ultra Rare/85.00"),
                product("mrd-25-en138", raiders + " (25th Anniversary Edition)", MIRROR, "English/Ultra Rare/22.90", "Portuguese/Ultra Rare/19.90"));
        sells(BLUE, product("sdk-en001", "Starter Deck: Kaiba", BLUE, "English/Ultra Rare/180.00"));
        sells(UTOPIA, product("ys11-en041", "Starter Deck: Dawn of the Xyz", UTOPIA, "English/Ultra Rare/3.00"));
        average("ys11-en041", "English", "Ultra Rare", "NM", "3.40");
    }

    /** "R$ 1.250,00", como o app escreve. */
    static String money(String reais) {
        return "R$\u00A0" + reais;
    }
}
