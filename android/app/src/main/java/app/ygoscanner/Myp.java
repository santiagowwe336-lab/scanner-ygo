package app.ygoscanner;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.ygoscanner.core.Language;
import app.ygoscanner.core.PriceBook;

/**
 * A API pública do MYP Cards: https://mypcards.github.io/mypcards-api. Ela pede que todo lugar que mostra os
 * preços diga que são do MYP Cards, com um link para o site.
 */
final class Myp {
    /** O nome, que nunca é partido no fim de uma linha. */
    static final String NAME = "MYP\u00A0Cards";
    static final String SITE = "https://mypcards.com", KEY_PAGE = SITE + "/acesso-api";
    /** Consultas por minuto de quem tem uma chave de acesso. */
    static final int KEYED = 60;
    private static final String ROOT = SITE + "/api/v1/", API = ROOT + "yugioh/";
    private static final int CONNECT_TIME = 10_000, READ_TIME = 20_000, MAX_BYTES = 8 << 20;

    private Myp() {}

    /** Uma resposta. */
    static final class Reply {
        /** limit e left: consultas por minuto, e quantas sobram agora; -1 se não vieram. */
        final int status, limit, left;
        final String body;
        /** O MYP reconheceu a chave de acesso. Uma chave errada vale como nenhuma. */
        final boolean keyed;

        Reply(int status, String body, int limit, int left, boolean keyed) {
            this.status = status;
            this.body = body;
            this.limit = limit;
            this.left = left;
            this.keyed = keyed;
        }
    }

    /** Quem vai à internet. Os testes põem outro no lugar. */
    interface Web {
        boolean online();

        /** key: a chave de acesso da pessoa, ou "". */
        Reply get(String url, String key) throws IOException;
    }

    /** O endereço de uma consulta de {@link PriceBook}. */
    static String url(String question) {
        if (PriceBook.isAverage(question)) return ROOT + question + "/historico";
        return PriceBook.isCode(question)
                ? API + "precos/" + Base64.encodeToString(question.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP)
                : API + "carta/" + Uri.encode(question);
    }

    /** Os produtos de uma resposta; nenhum se o MYP não tem a carta. Falha se ela não é o que a API promete. */
    static List<PriceBook.Product> products(Reply r) throws IOException, JSONException {
        if (r.status == 404 && new JSONObject(r.body).optString("code").endsWith("_not_found")) return Collections.emptyList();
        if (r.status != 200) throw new IOException("resposta " + r.status);
        JSONObject o = new JSONObject(r.body);
        List<PriceBook.Product> out = new ArrayList<>();
        if (o.has("points")) { // consulta de preço médio
            PriceBook.Product p = average(o);
            if (p != null) out.add(p);
        } else if (o.has("card_code")) out.add(product(o)); // consulta por código
        else {
            JSONArray all = o.getJSONArray("cards");
            for (int i = 0; i < all.length(); i++) out.add(product(all.getJSONObject(i)));
        }
        return out;
    }

    /** A mediana mais recente e a versão a que ela se refere, como o único anúncio de um produto; null se não há. */
    private static PriceBook.Product average(JSONObject o) throws JSONException {
        JSONObject v = o.optJSONObject("version");
        Language l = v == null ? null : PriceBook.language(text(v, "language_name"));
        JSONArray points = o.getJSONArray("points");
        for (int i = points.length() - 1; l != null && i >= 0; i--) {
            long cents = cents(points.getJSONObject(i), "median");
            if (cents == 0) continue;
            String condition = text(v, "condition");
            return new PriceBook.Product("", "", "", "", "", 0, condition.equals("NM") ? "" : condition,
                    Collections.singletonList(new PriceBook.Offer(l, text(v, "foil_name"), cents)));
        }
        return null;
    }

    private static PriceBook.Product product(JSONObject o) throws JSONException {
        List<PriceBook.Offer> offers = new ArrayList<>();
        JSONArray prices = o.getJSONArray("prices");
        for (int i = 0; i < prices.length(); i++) {
            JSONObject p = prices.getJSONObject(i);
            Language l = PriceBook.language(text(p, "language"));
            long cents = cents(p, "min_price");
            if (l != null && cents > 0) offers.add(new PriceBook.Offer(l, text(p, "printing"), cents));
        }
        String link = text(o, "link");
        return new PriceBook.Product(o.getString("card_code"), text(o, "edition_code"), text(o, "edition_en"), text(o, "name_en"),
                link.startsWith(SITE + "/") ? link : SITE, cents(o, "min_price"), text(o, "min_price_condition"), offers);
    }

    private static String text(JSONObject o, String field) {
        return o.isNull(field) ? "" : o.optString(field);
    }

    /** "3.50" -> 350; 0 se não há preço. */
    private static long cents(JSONObject o, String field) throws JSONException {
        String s = text(o, field);
        try {
            return s.isEmpty() ? 0 : new BigDecimal(s).movePointRight(2).longValue();
        } catch (NumberFormatException e) {
            throw new JSONException("preço: " + s);
        }
    }

    /** version: a do app, para o MYP saber de quem é a consulta. */
    static Web internet(Context c, String version) {
        ConnectivityManager net = c.getSystemService(ConnectivityManager.class);
        return new Web() {
            @Override
            public boolean online() {
                NetworkCapabilities n = net == null ? null : net.getNetworkCapabilities(net.getActiveNetwork());
                return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            }

            @Override
            public Reply get(String url, String key) throws IOException {
                HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                h.setConnectTimeout(CONNECT_TIME);
                h.setReadTimeout(READ_TIME);
                h.setInstanceFollowRedirects(false); // a chave não pode ir parar em outro endereço
                h.setRequestProperty("User-Agent", "card-scanner/" + version + " (Android)");
                h.setRequestProperty("Accept", "application/json");
                if (!key.isEmpty()) h.setRequestProperty("X-Api-Token", key);
                int status = h.getResponseCode();
                try (InputStream in = status < 400 ? h.getInputStream() : h.getErrorStream()) {
                    return new Reply(status, in == null ? "" : read(in), h.getHeaderFieldInt("X-Rate-Limit-Limit", -1),
                            h.getHeaderFieldInt("X-Rate-Limit-Remaining", -1),
                            !key.isEmpty() && h.getHeaderField("X-Api-Token-Notice") == null);
                }
            }
        };
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 14];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES) throw new IOException("resposta grande demais");
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
