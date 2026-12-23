package app.ygoscanner.core;

/**
 * Quando a próxima consulta pode sair, pelo limite que o servidor informa em cada resposta. Ele guarda até
 * limit créditos, gasta um por consulta e repõe um a cada 60 / limit segundos. As consultas comuns andam no
 * passo da reposição, sem gastar os créditos guardados: eles são para as cartas que acabaram de ser escaneadas.
 */
public final class Pace {
    /** O limite de quem não tem chave: vale até a primeira resposta. */
    public static final int FREE = 10;
    /** Folga em cada passo: o servidor conta em segundos inteiros. */
    private static final double SLACK = 1.08;
    /** Segundos parado depois de passar do limite, e depois de ser recusado; e a maior espera entre tentativas. */
    private static final double PAUSE = 60, REFUSAL = 30 * 60, LONGEST = 5 * 60;

    private int limit = FREE, left = FREE, failures;
    /** A última consulta, e até quando esperar por ter passado do limite ou por uma falha. */
    private double last = -1e9, pause = -1e9, until = -1e9;

    /** Segundos até a próxima consulta poder sair; 0 = já pode. */
    public synchronized double wait(double now, boolean urgent) {
        double step = 60.0 / limit * SLACK, since = now - last;
        // Uma leva escaneada depressa gasta os créditos: o passo dobra até metade deles voltar.
        double calm = urgent ? left > 0 ? 0 : step : left * 2 < limit ? 2 * step : step;
        return Math.max(0, Math.max(Math.max(until, pause) - now, calm - since));
    }

    /** O servidor respondeu; limit e left são os que ele informou, ou -1. */
    public synchronized void answered(double now, int limit, int left) {
        if (limit > 0) this.limit = limit;
        this.left = left >= 0 ? left : Math.max(0, this.left - 1);
        failures = 0;
        last = now;
    }

    /** Passou do limite (outro aparelho pode estar usando a mesma internet). */
    public synchronized void tooMany(double now) {
        left = 0;
        last = now;
        pause = now + PAUSE;
    }

    /** O servidor não quer responder a este app. */
    public synchronized void refused(double now) {
        last = now;
        until = now + REFUSAL;
    }

    /** Não veio resposta, ou veio uma que não dá para entender: cada tentativa espera o dobro da anterior. */
    public synchronized void failed(double now) {
        last = now;
        until = now + Math.min(LONGEST, 10 * Math.pow(2, Math.min(failures++, 10)));
    }

    /** A pessoa mandou tentar de novo: esquece as falhas, mas não o limite. */
    public synchronized void retry() {
        failures = 0;
        until = -1e9;
    }

    /** Outra chave, outro limite. */
    public synchronized void reset() {
        retry();
        limit = left = FREE;
        pause = -1e9;
    }

    /** Consultas por minuto, pelo que o servidor disse da última vez. */
    public synchronized int limit() {
        return limit;
    }
}
