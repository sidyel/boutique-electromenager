package sn.boutique;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import sn.boutique.serveur.ModeCommande;

/**
 * Point d'entrée de l'API de la boutique en ligne d'électroménager, de climatisation et de froid.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class BoutiqueApplication {

    public static void main(String[] args) {
        if (ModeCommande.demandee(args, System.getenv())) {
            // Une commande d'exploitation : le contexte s'arrête après l'avoir exécutée
            System.exit(SpringApplication.exit(
                    SpringApplication.run(BoutiqueApplication.class, ModeCommande.arguments(args))));
        }
        SpringApplication.run(BoutiqueApplication.class, args);
    }
}
