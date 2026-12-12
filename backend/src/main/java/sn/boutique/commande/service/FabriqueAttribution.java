package sn.boutique.commande.service;

import static sn.boutique.commande.service.CommandeService.nettoyer;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import sn.boutique.commande.dto.CreationCommandeRequete.AttributionRequete;
import sn.boutique.commande.modele.AttributionMarketing;
import sn.boutique.noyau.consentement.ConsentementService;
import sn.boutique.noyau.consentement.ConsentementService.Finalite;

/**
 * Origine marketing d'une commande ou d'une demande de devis. Les UTM, la page d'arrivée et le référent sont gardés
 * (nettoyés, tronqués). Les identifiants de clic et cookies Meta ne le sont qu'avec le consentement publicitaire du
 * visiteur (cookie du bandeau, lu par {@link ConsentementService}) ; ce consentement est gardé pour les envois différés.
 */
@Component
@RequiredArgsConstructor
public class FabriqueAttribution {

    private final ConsentementService consentement;

    public AttributionMarketing construire(AttributionRequete saisie, String adresseIp, String userAgent) {
        AttributionMarketing attribution = new AttributionMarketing();
        attribution.setAdresseIp(nettoyer(adresseIp, 45));
        attribution.setUserAgent(nettoyer(userAgent, 255));
        boolean publicite = consentement.autorise(Finalite.MESURE_PUBLICITAIRE);
        attribution.setConsentementPublicitaire(publicite);
        if (saisie == null) {
            return attribution;
        }
        attribution.setUtmSource(nettoyer(saisie.utmSource(), 100));
        attribution.setUtmMedium(nettoyer(saisie.utmMedium(), 100));
        attribution.setUtmCampagne(nettoyer(saisie.utmCampagne(), 150));
        attribution.setUtmContenu(nettoyer(saisie.utmContenu(), 150));
        attribution.setUtmTerme(nettoyer(saisie.utmTerme(), 150));
        attribution.setPageArrivee(nettoyer(saisie.pageArrivee(), 500));
        attribution.setReferent(nettoyer(saisie.referent(), 500));
        attribution.setPremiereSource(nettoyer(saisie.premiereSource(), 100));
        attribution.setPremierMedium(nettoyer(saisie.premierMedium(), 100));
        attribution.setPremiereCampagne(nettoyer(saisie.premiereCampagne(), 150));
        attribution.setPremierePageArrivee(nettoyer(saisie.premierePageArrivee(), 500));
        if (publicite) {
            attribution.setGclid(nettoyer(saisie.gclid(), 255));
            attribution.setGbraid(nettoyer(saisie.gbraid(), 255));
            attribution.setWbraid(nettoyer(saisie.wbraid(), 255));
            attribution.setFbclid(nettoyer(saisie.fbclid(), 255));
            attribution.setFbp(nettoyer(saisie.fbp(), 100));
            attribution.setFbc(nettoyer(saisie.fbc(), 300));
        }
        return attribution;
    }
}
