package app.ygoscanner.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

public class PaceTest {
    /** O limite como o servidor do MYP o conta: em segundos inteiros, arredondando para baixo o que repõe. */
    private static final class Server {
        final int limit;
        int credits;
        long seen;

        Server(int limit) {
            this.limit = this.credits = limit;
        }

        /** Os créditos que sobram, ou -1 se passou do limite. */
        int ask(double now) {
            long second = (long) Math.floor(now);
            credits = Math.min(limit, credits + (int) ((second - seen) * limit / 60));
            seen = second;
            if (credits < 1) return -1;
            return --credits;
        }
    }

    /** Uma hora de consultas; a cada period segundos, burst cartas são escaneadas de uma vez. Devolve quantas consultas saíram. */
    private static int hour(int limit, int burst, double period) {
        Server server = new Server(limit);
        Pace pace = new Pace();
        Random r = new Random(1);
        int urgent = 0, count = 0;
        double now = 1000, nextBurst = now + period;
        while (now < 4600) {
            if (now >= nextBurst) {
                urgent += burst;
                nextBurst += period;
            }
            double w = pace.wait(now, urgent > 0);
            if (w > 0) {
                now += Math.max(0.001, Math.min(w, nextBurst - now)); // como no app, em milissegundos inteiros
                continue;
            }
            int left = server.ask(now + 0.05 + r.nextDouble() * 0.3);
            now += 0.4 + r.nextDouble() * 0.3;
            assertTrue("passou do limite aos " + (now - 1000) + " s", left >= 0);
            pace.answered(now, limit, left);
            if (urgent > 0) urgent--;
            count++;
        }
        return count;
    }

    @Test
    public void neverGoesOverTheLimit() {
        for (int limit : new int[]{10, 60})
            for (int burst : new int[]{0, 1, 4, 30}) {
                int n = hour(limit, burst, 47);
                assertTrue(n + " consultas numa hora, com limite de " + limit + " por minuto e levas de " + burst, n > limit * 60 * 0.42 && n <= limit * 60 + limit);
            }
    }

    @Test
    public void newCardsDoNotWaitWhileThereAreCredits() {
        Pace p = new Pace();
        for (int left = 9; left >= 0; left--) {
            assertEquals(0, p.wait(100, true), 0);
            p.answered(100, 10, left);
        }
        assertEquals("sem créditos, espera um voltar", 6.5, p.wait(100, true), 0.1);
        assertEquals(0, p.wait(107, true), 0);
    }

    @Test
    public void otherCardsWaitForTheStep() {
        Pace p = new Pace();
        assertEquals(0, p.wait(100, false), 0);
        p.answered(100, 10, 9);
        assertEquals(6.5, p.wait(100, false), 0.1);
        p.answered(100, 10, 3);
        assertEquals("devagar até os créditos voltarem", 13, p.wait(100, false), 0.1);
        p.answered(100, 60, 59);
        assertEquals("com chave", 1.1, p.wait(100, false), 0.1);
        assertEquals(60, p.limit());
    }

    @Test
    public void waitsLongerAtEachFailure() {
        Pace p = new Pace();
        double[] waits = {10, 20, 40, 80, 160, 300, 300};
        for (double w : waits) {
            p.failed(100);
            assertEquals(w, p.wait(100, true), 0);
        }
        p.answered(500, 10, 9);
        p.failed(500);
        assertEquals("depois de uma resposta, recomeça", 10, p.wait(500, true), 0);
        p.tooMany(600);
        assertEquals(60, p.wait(600, true), 0);
        p.retry();
        assertEquals("insistir não fura o limite", 60, p.wait(600, true), 0);
        p.reset();
        assertEquals("outra chave, outro limite", 0, p.wait(600, true), 0);
        p.refused(700);
        assertEquals(1800, p.wait(700, true), 0);
        p.retry();
        assertEquals(0, p.wait(700, true), 0);
    }
}
