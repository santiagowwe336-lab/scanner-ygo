package app.ygoscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;

/** A conversa com a API do MYP Cards. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MypTest {
    private static Myp.Reply reply(int status, String body) {
        return new Myp.Reply(status, body, -1, -1, false);
    }

    @Test
    public void asksByNameOrByCode() {
        String api = "https://mypcards.com/api/v1/yugioh/";
        assertEquals(api + "carta/Ash%20Blossom%20%26%20Joyous%20Spring", Myp.url("Ash Blossom & Joyous Spring"));
        assertEquals(api + "carta/Number%2039%3A%20Utopia", Myp.url("Number 39: Utopia"));
        assertEquals("um código longo não ganha quebra de linha", api + "precos/eXVnaW9oX2xvYi0yNS1lbjAwNXAxMjM0NTY3ODkwMTIzNDU2Nzg5MDEyMzQ1Njc4OTAxMjM0NTY3ODkw",
                Myp.url("yugioh_lob-25-en005p1234567890123456789012345678901234567890"));
    }

    @Test
    public void readsBothKindsOfAnswer() throws Exception {
        String product = FakeMyp.product("lob-en005", "Legend of Blue Eyes White Dragon", "Dark Magician", "Japanese/Common/500.00", "English/Ultra Rare/320.00");
        assertEquals(1, Myp.products(reply(200, product)).size());
        assertEquals(2, Myp.products(reply(200, "{\"cards\":[" + product + "," + product + "]}")).size());
        assertEquals(0, Myp.products(reply(200, "{\"cards\":[]}")).size());
        assertEquals("o MYP não tem a carta", 0, Myp.products(reply(404, "{\"error\":\"x\",\"code\":\"card_not_found\",\"status\":404}")).size());
    }

    @Test
    public void readsTheAverage() throws Exception {
        assertEquals("https://mypcards.com/api/v1/produto/187044/historico", Myp.url("produto/187044"));
        String version = "{\"foil_name\":\"Ultra Rare\",\"condition\":\"NM\",\"language_name\":\"Portuguese\"}";
        assertEquals("o último dia pode vir vazio", 1, Myp.products(reply(200, "{\"version\":" + version + ",\"points\":[{\"median\":155},{\"median\":null}]}")).size());
        assertEquals(0, Myp.products(reply(200, "{\"version\":null,\"points\":[]}")).size());
        assertEquals(0, Myp.products(reply(404, "{\"code\":\"product_not_found\"}")).size());
    }

    /** Uma resposta que não é a prometida não pode virar "ninguém anuncia esta carta". */
    @Test
    public void refusesAnythingElse() throws Exception {
        assertThrows(JSONException.class, () -> Myp.products(reply(404, "<!DOCTYPE html><html>")));
        assertThrows(IOException.class, () -> Myp.products(reply(404, "{\"code\":\"route_missing\"}")));
        assertThrows(IOException.class, () -> Myp.products(reply(500, "")));
        assertThrows(IOException.class, () -> Myp.products(reply(301, "")));
        assertThrows(JSONException.class, () -> Myp.products(reply(200, "<html>espere um instante</html>")));
        assertThrows(JSONException.class, () -> Myp.products(reply(200, "{\"error\":\"manutenção\"}")));
        String product = FakeMyp.product("lob-en005", "x", "Dark Magician", "English/Ultra Rare/320.00");
        assertThrows(JSONException.class, () -> Myp.products(reply(200, product.replace("320.00", "a combinar"))));
        assertThrows("cortada no meio", JSONException.class, () -> Myp.products(reply(200, product.substring(0, product.length() - 20))));
    }

    // ------------------------------------------------------------------ pela rede

    /** Responde a uma conexão com o texto dado e devolve as linhas do pedido. */
    private static List<String> serve(ServerSocket server, String answer) throws IOException {
        try (Socket s = server.accept()) {
            s.setSoTimeout(5000);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            List<String> lines = new ArrayList<>();
            for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) lines.add(line);
            s.getOutputStream().write(answer.getBytes(StandardCharsets.UTF_8));
            return lines;
        }
    }

    private static String http(String status, String headers, String body) {
        return "HTTP/1.1 " + status + "\r\nContent-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\nConnection: close\r\n"
                + headers + "\r\n" + body;
    }

    private static List<String> asked;

    private static Myp.Reply roundtrip(String key, String answer) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            FutureTask<List<String>> serving = new FutureTask<>(() -> serve(server, answer));
            new Thread(serving).start();
            Myp.Reply r = Myp.internet(RuntimeEnvironment.getApplication(), "9.9").get("http://127.0.0.1:" + server.getLocalPort() + "/carta/x", key);
            asked = serving.get();
            return r;
        }
    }

    private static final String LIMITS = "x-rate-limit-limit: 10\r\nx-rate-limit-remaining: 7\r\n", NOTICE = "x-api-token-notice: no token\r\n";

    @Test
    public void saysOnlyWhatItNeeds() throws Exception {
        Myp.Reply r = roundtrip("", http("200 OK", LIMITS + NOTICE, "{\"nome\":\"Coleção\"}"));
        assertEquals(200, r.status);
        assertEquals("{\"nome\":\"Coleção\"}", r.body);
        assertEquals(10, r.limit);
        assertEquals(7, r.left);
        assertFalse(r.keyed);
        assertEquals("GET /carta/x HTTP/1.1", asked.get(0));
        String all = String.join("\n", asked);
        assertTrue(all, asked.contains("User-Agent: card-scanner/9.9 (Android)"));
        assertFalse("sem chave, nem o cabeçalho dela vai", all.toLowerCase().contains("x-api-token"));
    }

    @Test
    public void knowsWhetherTheKeyIsGood() throws Exception {
        Myp.Reply r = roundtrip("abc-123", http("200 OK", LIMITS, "{}"));
        assertTrue(asked.contains("X-Api-Token: abc-123"));
        assertTrue(r.keyed);
        assertFalse("o aviso só vem quando a chave não vale", roundtrip("abc-124", http("200 OK", LIMITS + NOTICE, "{}")).keyed);
    }

    @Test
    public void readsErrorsAndDoesNotFollowRedirects() throws Exception {
        Myp.Reply r = roundtrip("", http("404 Not Found", LIMITS, "{\"code\":\"card_not_found\"}"));
        assertEquals(404, r.status);
        assertEquals(0, Myp.products(r).size());
        assertEquals(429, roundtrip("", http("429 Too Many Requests", "", "")).status);
        assertEquals("a chave não pode ir parar em outro site", 302, roundtrip("abc-123", http("302 Found", "Location: http://127.0.0.1:1/\r\n", "")).status);
    }

    /** Uma consulta de verdade, só quando pedida: -Plive. */
    @Test
    public void theRealThingStillAnswersLikeThis() throws Exception {
        assumeTrue(System.getProperty("live") != null);
        Myp.Web web = Myp.internet(RuntimeEnvironment.getApplication(), "1.6");
        for (String question : new String[]{"Danger! Nessie!", "yugioh_lob-en005", "yugioh_nao-existe-en999", "produto/187044"}) {
            Myp.Reply r = web.get(Myp.url(question), "");
            System.out.println(question + ": " + r.status + ", limite " + r.limit + ", sobram " + r.left + ", " + r.body.length() + " letras");
            assertEquals(!question.contains("nao-existe"), !Myp.products(r).isEmpty());
            assertTrue(r.limit >= 10);
        }
    }
}
