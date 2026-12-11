package sn.boutique.serveur;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import sn.boutique.commande.facture.ProprietesFacture;
import sn.boutique.media.ReferencesMedias;
import sn.boutique.noyau.config.ProprietesBoutique;

/**
 * Réglages incompatibles avec une mise en ligne : le démarrage est refusé plutôt que de servir un site à moitié réglé.
 * <p>
 * « Production réelle » : profil {@code prod} sans {@code demo}, sur une adresse qui n'est pas celle de la machine (la pile
 * locale de développement tourne aussi en profil prod, sur {@code localhost}).
 * <p>
 * Mode préparation ({@code boutique.preparation}, posé par {@code boutique.sh}) : production fermée par mot de passe le
 * temps de saisir mentions et pages légales ; l'indexation et les flux y sont interdits.
 * <p>
 * Les autres gardes de démarrage : {@code VerificationMentionsLegales}, {@code VerificationLimitationDebit},
 * {@code VerificationSecretTotpDemo}, {@code JwtConfig}, {@code ChiffrementSecrets}.
 */
@Component
public class VerificationEnvironnement {

    /** Dossier des images de démonstration servi par le frontend ({@code ImportDonneesDemo}). */
    static final String IMAGES_DEMO = "/demo/images/";
    private static final Set<String> HOTES_LOCAUX = Set.of("localhost", "127.0.0.1", "[::1]");

    private final ReferencesMedias references;
    private final boolean productionReelle;
    private final boolean indexation;

    public VerificationEnvironnement(ProprietesBoutique boutique, ProprietesFacture facture, Environment environnement,
                                     ReferencesMedias references) {
        this.references = references;
        this.indexation = boutique.indexationAutorisee();
        boolean demo = environnement.acceptsProfiles(Profiles.of("demo"));
        boolean preparation = environnement.getProperty("boutique.preparation", Boolean.class, false);
        boolean flux = environnement.getProperty("boutique.flux.actifs", Boolean.class, false);
        URI adresse = URI.create(boutique.urlSite().strip());
        boolean local = hoteLocal(adresse);
        this.productionReelle = environnement.acceptsProfiles(Profiles.of("prod")) && !demo && !local;

        List<String> refus = new ArrayList<>();
        if (demo && indexation) {
            refus.add("le profil « demo » (données fictives) avec INDEXATION_AUTORISEE=true");
        }
        if ((productionReelle || indexation) && !"https".equalsIgnoreCase(adresse.getScheme())) {
            refus.add("URL_SITE doit commencer par https:// (« " + boutique.urlSite() + " »)");
        }
        if (productionReelle && !preparation && !facture.mentionsObligatoires()) {
            refus.add("FACTURE_MENTIONS_OBLIGATOIRES=false hors du mode préparation");
        }
        if (preparation && (indexation || flux)) {
            refus.add("le mode préparation avec INDEXATION_AUTORISEE=true ou FLUX_ACTIFS=true");
        }
        if (!refus.isEmpty()) {
            throw new IllegalStateException("Démarrage refusé : " + String.join(" ; ", refus) + ".");
        }
    }

    /** Adresse de la machine elle-même (pile locale de développement). */
    static boolean hoteLocal(URI adresse) {
        return adresse.getHost() != null && HOTES_LOCAUX.contains(adresse.getHost());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void verifierLesImagesDeDemonstration() {
        if (!productionReelle && !indexation) {
            return;
        }
        int citations = references.citant(IMAGES_DEMO).size();
        if (citations > 0) {
            throw new IllegalStateException("Démarrage refusé : " + citations + " valeur(s) de la base pointent vers "
                    + IMAGES_DEMO + " (images de démonstration, absentes de cette image Docker). La base de production ne "
                    + "doit jamais avoir reçu les données de démonstration.");
        }
    }
}
