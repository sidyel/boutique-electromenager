package sn.boutique.noyau.csv;

/** Écriture sûre d'une cellule CSV, partagée par tous les exports (pièces comptables, catalogue). */
public final class CelluleCsv {

    private CelluleCsv() {
    }

    /**
     * Cellule CSV : guillemets doublés, et une apostrophe devant tout texte qui commence par {@code = + - @} (ou une
     * tabulation, un retour chariot) pour qu'un tableur ne l'exécute jamais comme une formule (injection CSV).
     */
    public static String securisee(String valeur) {
        if (valeur == null) {
            return "";
        }
        String v = valeur.strip();
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }
}
