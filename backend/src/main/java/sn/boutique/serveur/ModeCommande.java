package sn.boutique.serveur;

import java.util.ArrayList;
import java.util.List;

/**
 * Démarrage du backend pour exécuter <strong>une</strong> commande d'exploitation puis s'arrêter
 * ({@code infra/serveur/boutique.sh}). La commande vient de la variable {@code BOUTIQUE_SERVEUR_COMMANDE} : il faut donc un
 * accès au serveur, aucune route HTTP n'y mène.
 */
public final class ModeCommande {

    public static final String PROPRIETE = "boutique.serveur.commande";
    private static final String VARIABLE = "BOUTIQUE_SERVEUR_COMMANDE";

    private ModeCommande() {
    }

    public static boolean demandee(String[] arguments, java.util.Map<String, String> environnement) {
        String variable = environnement.get(VARIABLE);
        if (variable != null && !variable.isBlank()) {
            return true;
        }
        for (String argument : arguments) {
            if (argument.startsWith("--" + PROPRIETE + "=")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Réglages imposés, prioritaires sur la configuration : serveur web fermé (port au hasard sur la boucle locale),
     * aucune tâche planifiée, aucune migration du schéma, et seulement les avertissements dans la sortie.
     */
    public static String[] arguments(String[] recus) {
        List<String> arguments = new ArrayList<>(List.of(recus));
        arguments.add("--server.port=0");
        arguments.add("--server.address=127.0.0.1");
        arguments.add("--boutique.planification.active=false");
        arguments.add("--spring.flyway.enabled=false");
        arguments.add("--spring.main.banner-mode=off");
        arguments.add("--logging.level.root=warn");
        arguments.add("--logging.level.sn.boutique=warn");
        return arguments.toArray(String[]::new);
    }
}
