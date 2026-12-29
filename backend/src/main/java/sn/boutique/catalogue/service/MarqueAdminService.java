package sn.boutique.catalogue.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.catalogue.depot.MarqueDepot;
import sn.boutique.catalogue.dto.MarqueAdmin.Detail;
import sn.boutique.catalogue.dto.MarqueAdmin.Ligne;
import sn.boutique.catalogue.dto.MarqueAdmin.Requete;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.media.EnvoiImages;
import sn.boutique.media.EnvoiImages.ImageEnvoyee;
import sn.boutique.media.MediaRetire;
import sn.boutique.media.StockageMedia.TypeRessource;
import sn.boutique.media.UsageImage;
import sn.boutique.noyau.erreur.ConfirmationRenommage;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.texte.Slugs;

/**
 * Marques dans le back-office (6d) : nom, adresse, logo, description et balises. Un changement d'adresse redirige l'ancienne
 * (301, {@link GestionSlugs}) ; une marque portée par des produits ne se supprime pas ; une marque modifiée entre-temps par
 * quelqu'un d'autre n'est jamais écrasée (409). Toute écriture vide les caches publics.
 */
@Service
@RequiredArgsConstructor
public class MarqueAdminService {

    static final int LONGUEUR_SLUG = 100;

    /** Résultat d'une modification : la fiche relue et les champs changés (journal avant/après). */
    public record Resultat(Detail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final MarqueDepot depot;
    private final GestionSlugs slugs;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher evenements;
    private final EnvoiImages envoiImages;
    private final TransactionTemplate transaction;

    @Transactional(readOnly = true)
    public List<Ligne> lister() {
        return jdbc.sql("""
                        select m.id, m.version, m.nom, m.slug, m.logo_url,
                               (select count(*) from produit p where p.marque_id = m.id) as produits
                          from marque m order by lower(m.nom), m.id
                        """)
                .query((rs, i) -> new Ligne(rs.getLong("id"), rs.getLong("version"), rs.getString("nom"),
                        rs.getString("slug"), rs.getString("logo_url"), rs.getInt("produits")))
                .list();
    }

    @Transactional(readOnly = true)
    public Detail lire(Long id) {
        return detail(trouver(id));
    }

    @Transactional
    public Detail creer(Requete requete) {
        return creer(requete, false);
    }

    /** {@code recupererAdresse} : l'adresse demandée peut être reprise à l'ancien nom d'une autre marque (redirection supprimée). */
    @Transactional
    public Detail creer(Requete requete, boolean recupererAdresse) {
        String slug = requete.slug() == null || requete.slug().isBlank()
                ? Slugs.depuis(requete.nom(), LONGUEUR_SLUG) : requete.slug();
        if (slug.isBlank()) {
            throw new RegleMetierException("SLUG_INVALIDE", "Le nom ne permet pas de fabriquer une adresse : saisissez-en une.");
        }
        verifierAdresse(slug, null, recupererAdresse);
        Marque marque = new Marque(requete.nom().strip(), slug);
        marque.setDescription(vide(requete.description()));
        marque.setMetaTitre(vide(requete.metaTitre()));
        marque.setMetaDescription(vide(requete.metaDescription()));
        depot.saveAndFlush(marque);
        publier("création de la marque " + slug);
        return detail(marque);
    }

    /** Modification sans confirmation de renommage : refusée si la marque, portée par des produits, change de nom ou d'adresse. */
    @Transactional
    public Resultat modifier(Long id, Requete requete) {
        return modifier(id, requete, false, false);
    }

    @Transactional
    public Resultat modifier(Long id, Requete requete, boolean renommageConfirme, boolean recupererAdresse) {
        Marque marque = trouver(id);
        if (requete.version() == null || requete.version() != marque.getVersion()) {
            throw conflitConcurrent();
        }
        String nomDemande = requete.nom().strip();
        String slugDemande = requete.slug() == null || requete.slug().isBlank() ? marque.getSlug() : requete.slug();
        if (!slugDemande.equals(marque.getSlug())) {
            // Adresse prise : signalée (ou récupérée) avant de demander la confirmation du renommage
            verifierAdresse(slugDemande, id, recupererAdresse);
        }
        int produits = nombreProduits(id);
        ConfirmationRenommage.verifier(renommageConfirme, marque.getNom(), nomDemande, marque.getSlug(), slugDemande, produits,
                ConfirmationRenommage.nombre(produits, "produit (brouillons compris) passera", "produits (brouillons compris) passeront")
                        + " de « " + marque.getNom() + " » à « " + nomDemande + " »",
                "L'adresse /marque/" + marque.getSlug() + " redirigera définitivement (301) vers /marque/" + slugDemande + ".");
        Map<String, Object> avant = new LinkedHashMap<>();
        Map<String, Object> apres = new LinkedHashMap<>();
        noter(avant, apres, "nom", marque.getNom(), requete.nom().strip());
        marque.setNom(requete.nom().strip());

        String nouveauSlug = requete.slug() == null || requete.slug().isBlank() ? marque.getSlug() : requete.slug();
        if (!nouveauSlug.equals(marque.getSlug())) {
            slugs.verifierLibre(TypeEntiteSlug.MARQUE, nouveauSlug, id, depot.findBySlug(nouveauSlug).map(Marque::getId),
                    "une autre marque");
            slugs.enregistrerChangement(TypeEntiteSlug.MARQUE, id, marque.getSlug(), nouveauSlug);
            noter(avant, apres, "slug", marque.getSlug(), nouveauSlug);
            marque.setSlug(nouveauSlug);
        }
        noter(avant, apres, "description", marque.getDescription(), vide(requete.description()));
        marque.setDescription(vide(requete.description()));
        noter(avant, apres, "metaTitre", marque.getMetaTitre(), vide(requete.metaTitre()));
        marque.setMetaTitre(vide(requete.metaTitre()));
        noter(avant, apres, "metaDescription", marque.getMetaDescription(), vide(requete.metaDescription()));
        marque.setMetaDescription(vide(requete.metaDescription()));
        enregistrer(marque);
        publier("marque " + marque.getSlug());
        return new Resultat(detail(marque), avant, apres);
    }

    /** Suppression d'une marque sans produit. Renvoie un résumé pour le journal. */
    @Transactional
    public Map<String, Object> supprimer(Long id) {
        Marque marque = trouver(id);
        int produits = nombreProduits(id);
        if (produits > 0) {
            throw new ConflitException("MARQUE_UTILISEE", "Cette marque est portée par " + produits
                    + " produit(s) : changez leur marque (ou supprimez-les) avant de la supprimer.");
        }
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("slug", marque.getSlug());
        resume.put("intitule", marque.getNom());
        retirerFichier(marque.getLogoIdPublic(), "suppression de la marque " + marque.getSlug());
        depot.delete(marque);
        depot.flush();
        jdbc.sql("delete from historique_slug where type_entite = 'MARQUE' and entite_id = :id").param("id", id).update();
        publier("suppression de la marque " + resume.get("slug"));
        return resume;
    }

    /** Remplace le logo (SVG accepté, nettoyé). Envoi hors transaction ; l'ancien fichier est supprimé après la validation. */
    public Detail remplacerLogo(Long id, MultipartFile fichier) {
        String slug = transaction.execute(statut -> trouver(id).getSlug());
        ImageEnvoyee image = envoiImages.envoyer(fichier, UsageImage.LOGO, "marque-" + slug);
        try {
            return transaction.execute(statut -> {
                Marque marque = trouver(id);
                retirerFichier(marque.getLogoIdPublic(), "remplacement du logo de la marque " + marque.getSlug());
                marque.setLogoUrl(image.url());
                marque.setLogoIdPublic(image.idPublic());
                enregistrer(marque);
                publier("logo de la marque " + marque.getSlug());
                return detail(marque);
            });
        } catch (RuntimeException e) {
            envoiImages.annuler(image, "enregistrement impossible, marque " + id);
            throw e;
        }
    }

    @Transactional
    public Detail retirerLogo(Long id) {
        Marque marque = trouver(id);
        retirerFichier(marque.getLogoIdPublic(), "retrait du logo de la marque " + marque.getSlug());
        marque.setLogoUrl(null);
        marque.setLogoIdPublic(null);
        enregistrer(marque);
        publier("logo de la marque " + marque.getSlug());
        return detail(marque);
    }

    // ---------------------------------------------------------------------------------------------- aides

    private void verifierAdresse(String slug, Long id, boolean recuperer) {
        slugs.verifierLibreOuRecuperer(TypeEntiteSlug.MARQUE, slug, id, depot.findBySlug(slug).map(Marque::getId), "une autre marque",
                recuperer, autre -> "la marque « " + depot.findById(autre).map(Marque::getNom).orElse("n° " + autre) + " »", "/marque/");
    }

    private Marque trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Marque", String.valueOf(id)));
    }

    private static String vide(String texte) {
        return texte == null || texte.isBlank() ? null : texte.strip();
    }

    private static void noter(Map<String, Object> avant, Map<String, Object> apres, String cle, Object ancien, Object nouveau) {
        if (!Objects.equals(ancien, nouveau)) {
            avant.put(cle, ancien);
            apres.put(cle, nouveau);
        }
    }

    private void enregistrer(Marque marque) {
        try {
            depot.saveAndFlush(marque);
        } catch (OptimisticLockingFailureException e) {
            throw conflitConcurrent();
        }
    }

    private void retirerFichier(String idPublic, String raison) {
        if (idPublic != null) {
            evenements.publishEvent(new MediaRetire(idPublic, TypeRessource.IMAGE, raison));
        }
    }

    private void publier(String origine) {
        evenements.publishEvent(new DonneesPubliquesModifiees(origine));
    }

    private int nombreProduits(Long id) {
        return jdbc.sql("select count(*) from produit where marque_id = :id").param("id", id).query(Integer.class).single();
    }

    private static ConflitException conflitConcurrent() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Cette marque a été modifiée entre-temps par quelqu'un d'autre : rechargez la page avant de réessayer.");
    }

    private Detail detail(Marque m) {
        return new Detail(m.getId(), m.getVersion(), m.getNom(), m.getSlug(), m.getLogoUrl(), m.getDescription(),
                m.getMetaTitre(), m.getMetaDescription(), nombreProduits(m.getId()));
    }
}
