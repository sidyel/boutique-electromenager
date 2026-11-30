package sn.boutique.commande.facture;

import java.util.List;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import sn.boutique.contenu.depot.PageStatiqueDepot;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.service.PageAdminService;
import sn.boutique.noyau.config.ProprietesBoutique;

/**
 * Les factures doivent porter les mentions légales du vendeur (raison sociale, NINEA, RCCM, siège), lues dans
 * {@code parametres_site} (réglées par l'admin).
 * <ul>
 *   <li>Mentions manquantes : avertissement très visible dans les journaux à chaque démarrage, les factures se
 *   génèrent quand même (développement, démonstration).</li>
 *   <li>Mentions manquantes <strong>et</strong> mise en production (indexation autorisée, ou profil {@code prod}
 *   quand {@code boutique.facture.mentions-obligatoires} est vrai) : le démarrage échoue.</li>
 * </ul>
 * Même règle pour les <strong>pages légales</strong> (CGV, mentions légales, confidentialité, livraison, retours) : en
 * production, chacune doit être publiée et marquée relue (sans le bandeau « À FAIRE RELIRE PAR UN JURISTE »), sinon le
 * démarrage échoue ; ailleurs, simple avertissement.
 * Le profil {@code demo} (jeu de données de démonstration) n'est jamais une production : il ne bloque pas.
 */
@Slf4j
@Component
public class VerificationMentionsLegales {

    private final ProprietesFacture facture;
    private final ProprietesBoutique boutique;
    private final Environment environnement;
    private final ParametresSiteDepot parametresDepot;
    private final PageStatiqueDepot pagesDepot;

    public VerificationMentionsLegales(ProprietesFacture facture, ProprietesBoutique boutique,
                                       Environment environnement, ParametresSiteDepot parametresDepot,
                                       PageStatiqueDepot pagesDepot) {
        this.facture = facture;
        this.boutique = boutique;
        this.environnement = environnement;
        this.parametresDepot = parametresDepot;
        this.pagesDepot = pagesDepot;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void verifier() {
        verifierPagesLegales();
        List<String> manquantes = MentionsFactureService.manquantes(parametresDepot.lire());
        if (manquantes.isEmpty()) {
            return;
        }
        if (miseEnProduction()) {
            throw new IllegalStateException("Mentions légales des factures manquantes : " + String.join(", ", manquantes)
                    + ". Renseignez-les avant de passer en production (indexation autorisée ou profil prod).");
        }
        log.warn("""

                ==========================================================================================
                AVERTISSEMENT : mentions légales des factures non renseignées ({}).
                Les factures sont générées sans ces mentions : acceptable en développement uniquement.
                Renseignez-les : PUT /api/admin/parametres/facturation.
                Le démarrage sera refusé en production tant qu'elles sont vides.
                ==========================================================================================""",
                String.join(", ", manquantes));
    }

    private void verifierPagesLegales() {
        List<String> aReprendre = PageAdminService.pagesLegalesAReprendre(pagesDepot);
        if (aReprendre.isEmpty()) {
            return;
        }
        if (miseEnProduction()) {
            throw new IllegalStateException("Pages légales non prêtes : " + String.join(", ", aReprendre)
                    + ". Chacune doit être publiée et marquée relue (sans le bandeau « À FAIRE RELIRE PAR UN JURISTE ») avant de passer"
                    + " en production (indexation autorisée ou profil prod).");
        }
        log.warn("AVERTISSEMENT : pages légales non prêtes ({}). Le démarrage sera refusé en production tant qu'elles ne sont pas"
                + " publiées et marquées relues (écran Pages de l'administration).", String.join(", ", aReprendre));
    }

    boolean miseEnProduction() {
        if (boutique.indexationAutorisee()) {
            return true;
        }
        return facture.mentionsObligatoires() && environnement.acceptsProfiles(Profiles.of("prod"))
                && !environnement.acceptsProfiles(Profiles.of("demo"));
    }
}
