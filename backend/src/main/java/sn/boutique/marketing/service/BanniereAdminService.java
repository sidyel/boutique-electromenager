package sn.boutique.marketing.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.contenu.service.ParametresSiteAdminService;
import sn.boutique.marketing.depot.BanniereDepot;
import sn.boutique.marketing.dto.BanniereAdmin.Detail;
import sn.boutique.marketing.dto.BanniereAdmin.Ligne;
import sn.boutique.marketing.dto.BanniereAdmin.Requete;
import sn.boutique.marketing.modele.Banniere;
import sn.boutique.marketing.modele.EmplacementBanniere;
import sn.boutique.media.MediaRetire;
import sn.boutique.media.StockageMedia.TypeRessource;
import sn.boutique.noyau.erreur.AvertissementRequisException;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Bannières du back-office (6f-1) : emplacement, images pour ordinateur et mobile (envoyées avant par
 * {@code ImagesBannieresService}), programmation par dates, lien.
 * <p>
 * Un texte qui promet un moyen de paiement inactif demande confirmation (409 {@code AVERTISSEMENT}). Une image remplacée ou
 * une bannière supprimée libère ses fichiers sur le stockage <strong>après</strong> la validation de la transaction. Tout
 * changement vide les caches publics.
 */
@Service
@RequiredArgsConstructor
public class BanniereAdminService {

    public record Resultat(Detail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final BanniereDepot depot;
    private final CategorieDepot categorieDepot;
    private final ParametresSiteAdminService parametres;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public List<Ligne> lister() {
        Instant maintenant = horloge.instant();
        return depot.findAll().stream()
                .sorted(Comparator.comparing(Banniere::getEmplacement).thenComparingInt(Banniere::getPosition)
                        .thenComparing(Banniere::getId))
                .map(b -> new Ligne(b.getId(), b.getEmplacement(), b.getCategorie() == null ? null : b.getCategorie().getId(),
                        b.getCategorie() == null ? null : b.getCategorie().getNom(), b.getImageOrdinateurUrl(),
                        b.getImageMobileUrl(), b.getTitre(), b.getPosition(), b.isActif(), b.getDateDebut(), b.getDateFin(),
                        etat(b, maintenant)))
                .toList();
    }

    @Transactional(readOnly = true)
    public Detail lire(Long id) {
        return detail(trouver(id));
    }

    @Transactional
    public Detail creer(Requete requete, boolean confirmer) {
        verifier(requete, confirmer);
        Banniere b = new Banniere(requete.emplacement(), requete.imageOrdinateurUrl(), requete.imageMobileUrl(),
                requete.texteAlternatif().strip());
        appliquer(b, requete);
        enregistrer(b);
        publier("création d'une bannière");
        return detail(b);
    }

    @Transactional
    public Resultat modifier(Long id, Requete requete, boolean confirmer) {
        Banniere b = trouver(id);
        if (requete.version() == null || requete.version() != b.getVersion()) {
            throw conflitConcurrent();
        }
        verifier(requete, confirmer);
        Map<String, Object> avant = instantane(b);
        String ancienneOrdinateur = b.getImageOrdinateurIdPublic();
        String ancienneMobile = b.getImageMobileIdPublic();
        b.setEmplacement(requete.emplacement());
        appliquer(b, requete);
        enregistrer(b);
        retirerSiRemplacee(ancienneOrdinateur, b.getImageOrdinateurIdPublic(), "image remplacée (bannière " + id + ")");
        retirerSiRemplacee(ancienneMobile, b.getImageMobileIdPublic(), "image remplacée (bannière " + id + ")");
        Map<String, Object> apres = instantane(b);
        Map<String, Object> avantChange = new LinkedHashMap<>();
        Map<String, Object> apresChange = new LinkedHashMap<>();
        apres.forEach((cle, valeur) -> {
            if (!Objects.equals(avant.get(cle), valeur)) {
                avantChange.put(cle, avant.get(cle));
                apresChange.put(cle, valeur);
            }
        });
        publier("bannière " + id);
        return new Resultat(detail(b), avantChange, apresChange);
    }

    @Transactional
    public Map<String, Object> supprimer(Long id) {
        Banniere b = trouver(id);
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("emplacement", b.getEmplacement().name());
        resume.put("titre", b.getTitre());
        resume.put("imageOrdinateurUrl", b.getImageOrdinateurUrl());
        depot.delete(b);
        depot.flush();
        retirerSiRemplacee(b.getImageOrdinateurIdPublic(), null, "bannière " + id + " supprimée");
        retirerSiRemplacee(b.getImageMobileIdPublic(), null, "bannière " + id + " supprimée");
        publier("suppression d'une bannière");
        return resume;
    }

    // ------------------------------------------------------------------------------------------------ aides

    private void verifier(Requete r, boolean confirmer) {
        if (r.emplacement() == EmplacementBanniere.ENTETE_CATEGORIE && r.categorieId() == null) {
            throw new RegleMetierException("CATEGORIE_OBLIGATOIRE", "Une bannière d'en-tête de catégorie doit désigner sa catégorie.");
        }
        if (r.emplacement() != EmplacementBanniere.ENTETE_CATEGORIE && r.categorieId() != null) {
            throw new RegleMetierException("CATEGORIE_INTERDITE", "Seule une bannière d'en-tête de catégorie désigne une catégorie.");
        }
        if (r.dateDebut() != null && r.dateFin() != null && !r.dateFin().isAfter(r.dateDebut())) {
            throw new RegleMetierException("PERIODE_INVALIDE", "La date de fin doit suivre la date de début.");
        }
        if (!confirmer) {
            Map<String, String> textes = new LinkedHashMap<>();
            textes.put("Le titre de la bannière", vide(r.titre()));
            textes.put("Le sous-titre de la bannière", vide(r.sousTitre()));
            textes.put("Le texte du bouton de la bannière", vide(r.texteBouton()));
            textes.put("Le texte alternatif de la bannière", vide(r.texteAlternatif()));
            List<String> avertissements = parametres.avertissementsPaiement(textes);
            if (!avertissements.isEmpty()) {
                throw new AvertissementRequisException(avertissements);
            }
        }
    }

    private void appliquer(Banniere b, Requete r) {
        Categorie categorie = null;
        if (r.categorieId() != null) {
            categorie = categorieDepot.findById(r.categorieId())
                    .orElseThrow(() -> new RegleMetierException("CATEGORIE_INCONNUE", "La catégorie désignée n'existe pas."));
        }
        b.setCategorie(categorie);
        b.setImageOrdinateurUrl(r.imageOrdinateurUrl());
        b.setImageMobileUrl(r.imageMobileUrl());
        b.setImageOrdinateurIdPublic(nul(r.imageOrdinateurIdPublic()));
        b.setImageMobileIdPublic(nul(r.imageMobileIdPublic()));
        b.setTexteAlternatif(r.texteAlternatif().strip());
        b.setTitre(nul(r.titre()));
        b.setSousTitre(nul(r.sousTitre()));
        b.setTexteBouton(nul(r.texteBouton()));
        b.setLien(nul(r.lien()));
        b.setPosition(r.position());
        b.setActif(r.actif());
        b.setDateDebut(r.dateDebut());
        b.setDateFin(r.dateFin());
    }

    private void retirerSiRemplacee(String ancien, String nouveau, String raison) {
        if (ancien != null && !ancien.equals(nouveau)) {
            evenements.publishEvent(new MediaRetire(ancien, TypeRessource.IMAGE, raison));
        }
    }

    private Detail detail(Banniere b) {
        return new Detail(b.getId(), b.getVersion(), b.getEmplacement(), b.getCategorie() == null ? null : b.getCategorie().getId(),
                b.getCategorie() == null ? null : b.getCategorie().getNom(), b.getImageOrdinateurUrl(), b.getImageMobileUrl(),
                b.getImageOrdinateurIdPublic(), b.getImageMobileIdPublic(), b.getTexteAlternatif(), b.getTitre(),
                b.getSousTitre(), b.getTexteBouton(), b.getLien(), b.getPosition(), b.isActif(), b.getDateDebut(),
                b.getDateFin(), etat(b, horloge.instant()));
    }

    static String etat(Banniere b, Instant maintenant) {
        if (!b.isActif()) {
            return "INACTIVE";
        }
        if (b.getDateDebut() != null && maintenant.isBefore(b.getDateDebut())) {
            return "PROGRAMMEE";
        }
        if (b.getDateFin() != null && !maintenant.isBefore(b.getDateFin())) {
            return "TERMINEE";
        }
        return "ACTIVE";
    }

    private static Map<String, Object> instantane(Banniere b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("emplacement", b.getEmplacement().name());
        m.put("categorieId", b.getCategorie() == null ? null : b.getCategorie().getId());
        m.put("imageOrdinateurUrl", b.getImageOrdinateurUrl());
        m.put("imageMobileUrl", b.getImageMobileUrl());
        m.put("texteAlternatif", b.getTexteAlternatif());
        m.put("titre", b.getTitre());
        m.put("sousTitre", b.getSousTitre());
        m.put("texteBouton", b.getTexteBouton());
        m.put("lien", b.getLien());
        m.put("position", b.getPosition());
        m.put("actif", b.isActif());
        m.put("dateDebut", b.getDateDebut() == null ? null : b.getDateDebut().toString());
        m.put("dateFin", b.getDateFin() == null ? null : b.getDateFin().toString());
        return m;
    }

    private Banniere trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Bannière", String.valueOf(id)));
    }

    private void enregistrer(Banniere b) {
        try {
            depot.saveAndFlush(b);
        } catch (OptimisticLockingFailureException e) {
            throw conflitConcurrent();
        }
    }

    private void publier(String origine) {
        evenements.publishEvent(new DonneesPubliquesModifiees(origine));
    }

    private static String vide(String texte) {
        return texte == null ? "" : texte;
    }

    private static String nul(String texte) {
        return texte == null || texte.isBlank() ? null : texte.strip();
    }

    private static ConflitException conflitConcurrent() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Cette bannière a été modifiée entre-temps par quelqu'un d'autre : rechargez la page avant de réessayer.");
    }
}
