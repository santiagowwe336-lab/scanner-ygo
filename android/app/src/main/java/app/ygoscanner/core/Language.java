package app.ygoscanner.core;

import java.util.Locale;

/** Idiomas em que o TCG imprime cartas, com as letras de cada um no código da edição. */
public enum Language {
    EN("Inglês", "EN", "E", "A", "AE", ""),  // sem letra ("LOB-001"): inglês da América do Norte
    PT("Português", "PT", "P"),
    ES("Espanhol", "SP", "S"),
    FR("Francês", "FR", "F", "C"),           // C = francês do Canadá
    DE("Alemão", "DE", "G"),
    IT("Italiano", "IT", "I");

    /** Como o idioma vai para a planilha. */
    public final String label;
    /** Letras no código, da forma atual para as antigas. */
    final String[] letters;

    Language(String label, String... letters) {
        this.label = label;
        this.letters = letters;
    }

    /** Letras do código atual: "EN", "PT", "SP"... */
    public String modern() {
        return letters[0];
    }

    /** "PT" ou "P" -> PT; "" -> EN (código sem letra). null se não são letras de idioma do TCG. */
    public static Language ofLetters(String s) {
        String u = s == null ? "" : s.toUpperCase(Locale.ROOT);
        for (Language l : values()) for (String x : l.letters) if (x.equals(u)) return l;
        return null;
    }

    /** "Português" -> PT; null se não é um dos idiomas do TCG. */
    public static Language ofLabel(String label) {
        for (Language l : values()) if (l.label.equalsIgnoreCase(label == null ? "" : label.trim())) return l;
        return null;
    }
}
