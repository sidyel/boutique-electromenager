package sn.boutique.contenu.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.HistoriqueSlugDepot;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.catalogue.service.GestionSlugs;
import sn.boutique.contenu.depot.PageStatiqueDepot;
import sn.boutique.contenu.dto.ContenuAdmin.ModelePage;
import sn.boutique.contenu.dto.ContenuAdmin.PageDetail;
import sn.boutique.contenu.dto.ContenuAdmin.PageLigne;
import sn.boutique.contenu.dto.ContenuAdmin.PageRequete;
import sn.boutique.contenu.modele.PageStatique;
import sn.boutique.noyau.erreur.AvertissementRequisException;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.texte.Slugs;

/**
 * Pages de contenu fixe du back-office (6f-2) : CGV, mentions légales, confidentialité, livraison, retours, à propos, contact.
 * <p>
 * Le HTML est nettoyé côté serveur ({@link NettoyeurHtml}). Un changement d'adresse garde l'ancienne (301). Les pages légales
 * partent d'un <strong>modèle à faire relire par un juriste</strong> : tant que la page porte ce marqueur, sa publication demande
 * une confirmation explicite (409 {@code AVERTISSEMENT}, {@code confirmer=true}). Tout changement vide les caches publics.
 */
@Service
@RequiredArgsConstructor
public class PageAdminService {

    /** Adresses réservées : routes de l'application, qu'une page ne doit jamais masquer. */
    static final Set<String> RESERVES = Set.of("admin", "api", "blog", "produit", "categorie", "marque", "recherche", "panier",
            "commande", "compte", "compte-supprime", "connexion", "inscription", "mot-de-passe-oublie", "suivi", "guide-style",
            "collection", "collections", "sitemap", "robots", "assets", "polices", "images", "demo",
            "quelle-puissance-climatiseur");

    /** Modèles de départ : adresse → titre. Le fichier est {@code contenu/modeles/{adresse}.html}. */
    static final Map<String, String> MODELES = Map.of(
            "cgv", "Conditions générales de vente",
            "mentions-legales", "Mentions légales",
            "confidentialite", "Politique de confidentialité",
            "livraison", "Livraison",
            "retours-garantie", "Retours et garantie");

    /**
     * Titres des pages légales (CGV, mentions légales, confidentialité, livraison, retours) qui ne sont pas prêtes pour la
     * production : absentes, non publiées, non marquées comme relues, ou contenant encore le bandeau « À FAIRE RELIRE PAR UN
     * JURISTE ». Règle unique, partagée par le panneau « ce qui manque pour la production » et par le contrôle de démarrage.
     */
    public static List<String> pagesLegalesAReprendre(PageStatiqueDepot pages) {
        List<String> titres = new ArrayList<>();
        for (Map.Entry<String, String> modele : new TreeMap<>(MODELES).entrySet()) {
            var page = pages.findBySlug(modele.getKey());
            boolean prete = page.isPresent() && page.get().isPubliee() && !page.get().isARelire()
                    && !page.get().getContenu().contains(MARQUEUR_JURISTE);
            if (!prete) {
                titres.add(modele.getValue());
            }
        }
        return titres;
    }

    /** Marqueurs : tant qu'ils figurent dans la page, elle n'a pas été relue. */
    static final String MARQUEUR_JURISTE = "À FAIRE RELIRE PAR UN JURISTE";
    static final String MARQUEUR_A_COMPLETER = "[À COMPLÉTER";

    public record Resultat(PageDetail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final PageStatiqueDepot depot;
    private final HistoriqueSlugDepot historiqueDepot;
    private final GestionSlugs slugs;
    private final NettoyeurHtml nettoyeur;
    private final ApplicationEventPublisher evenements;

    @Transactional(readOnly = true)
    public List<PageLigne> lister() {
        return depot.findAll().stream()
                .sorted((a, b) -> a.getTitre().compareToIgnoreCase(b.getTitre()))
                .map(PageAdminService::ligne).toList();
    }

    @Transactional(readOnly = true)
    public PageDetail lire(Long id) {
        return detail(trouver(id));
    }

    /** Les cinq modèles légaux, avec l'indication « une page existe déjà à cette adresse ». */
    @Transactional(readOnly = true)
    public List<ModelePage> modeles() {
        return MODELES.entrySet().stream()
                .sorted(Map.Entry.comparingByValue())
                .map(e -> new ModelePage(e.getKey(), e.getValue(), depot.existsBySlug(e.getKey()))).toList();
    }

    /** Crée la page à partir du modèle : brouillon, marquée « à relire ». Refusé si l'adresse est déjà prise. */
    @Transactional
    public PageDetail creerDepuisModele(String slug) {
        String titre = MODELES.get(slug);
        if (titre == null) {
            throw new RessourceIntrouvableException("Modèle de page", slug);
        }
        if (depot.existsBySlug(slug)) {
            throw new ConflitException("SLUG_DEJA_UTILISE", "Une page existe déjà à l'adresse « " + slug + " ».");
        }
        PageStatique page = new PageStatique(slug, titre, nettoyeur.nettoyer(lireModele(slug)));
        page.setPubliee(false);
        page.setARelire(true);
        enregistrer(page);
        publier("création de la page " + slug);
        return detail(page);
    }

    @Transactional
    public PageDetail creer(PageRequete requete, boolean confirmer) {
        String slug = slugDe(requete, null);
        verifierSlug(slug, null);
        String contenu = contenuNettoye(requete);
        verifierPublication(requete.publiee(), requete.aRelire(), contenu, confirmer);
        PageStatique page = new PageStatique(slug, requete.titre().strip(), contenu);
        appliquer(page, requete, contenu);
        enregistrer(page);
        publier("création de la page " + slug);
        return detail(page);
    }

    @Transactional
    public Resultat modifier(Long id, PageRequete requete, boolean confirmer) {
        PageStatique page = trouver(id);
        if (requete.version() == null || requete.version() != page.getVersion()) {
            throw conflitConcurrent();
        }
        String slug = slugDe(requete, page.getSlug());
        verifierSlug(slug, id);
        String contenu = contenuNettoye(requete);
        verifierPublication(requete.publiee(), requete.aRelire(), contenu, confirmer);
        Map<String, Object> avant = instantane(page);
        String ancienSlug = page.getSlug();
        page.setSlug(slug);
        page.setTitre(requete.titre().strip());
        appliquer(page, requete, contenu);
        enregistrer(page);
        if (!ancienSlug.equals(slug)) {
            slugs.enregistrerChangement(TypeEntiteSlug.PAGE, id, ancienSlug, slug);
        }
        Map<String, Object> apres = instantane(page);
        Map<String, Object> avantChange = new LinkedHashMap<>();
        Map<String, Object> apresChange = new LinkedHashMap<>();
        apres.forEach((cle, valeur) -> {
            if (!Objects.equals(avant.get(cle), valeur)) {
                avantChange.put(cle, cle.equals("contenu") ? "(" + longueur(avant.get(cle)) + " caractères)" : avant.get(cle));
                apresChange.put(cle, cle.equals("contenu") ? "(" + longueur(valeur) + " caractères)" : valeur);
            }
        });
        publier("page " + slug);
        return new Resultat(detail(page), avantChange, apresChange);
    }

    @Transactional
    public Map<String, Object> supprimer(Long id) {
        PageStatique page = trouver(id);
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("slug", page.getSlug());
        resume.put("titre", page.getTitre());
        resume.put("publiee", page.isPubliee());
        depot.delete(page);
        depot.flush();
        historiqueDepot.deleteByTypeEntiteAndEntiteId(TypeEntiteSlug.PAGE, id);
        publier("suppression de la page " + resume.get("slug"));
        return resume;
    }

    // ------------------------------------------------------------------------------------------------ aides

    private String slugDe(PageRequete requete, String courant) {
        if (requete.slug() != null && !requete.slug().isBlank()) {
            return requete.slug();
        }
        return courant != null ? courant : Slugs.depuis(requete.titre(), 100);
    }

    private void verifierSlug(String slug, Long id) {
        if (slug == null || !Slugs.valide(slug) || slug.length() > 100) {
            throw new RegleMetierException("SLUG_INVALIDE", "L'adresse doit être en minuscules, chiffres et tirets (100 caractères au plus).");
        }
        if (RESERVES.contains(slug)) {
            throw new RegleMetierException("SLUG_RESERVE", "L'adresse « " + slug + " » est réservée à une rubrique du site.");
        }
        Optional<Long> courant = depot.findBySlug(slug).map(PageStatique::getId);
        slugs.verifierLibre(TypeEntiteSlug.PAGE, slug, id, courant, "une autre page");
    }

    private String contenuNettoye(PageRequete requete) {
        String contenu = nettoyeur.nettoyer(requete.contenu());
        if (contenu == null) {
            throw new RegleMetierException("CONTENU_REQUIS", "Le contenu de la page est vide (ou ne contenait que du HTML non autorisé).");
        }
        return contenu;
    }

    /** Publier une page qui porte encore un marqueur de modèle demande une confirmation explicite. */
    private static void verifierPublication(boolean publiee, boolean aRelire, String contenu, boolean confirmer) {
        if (!publiee || confirmer) {
            return;
        }
        List<String> avertissements = new ArrayList<>();
        if (aRelire || contenu.contains(MARQUEUR_JURISTE)) {
            avertissements.add("Cette page est un modèle de départ qui n'a pas été relu par un juriste. La publier engage la boutique : "
                    + "faites-la relire, retirez le bandeau « " + MARQUEUR_JURISTE + " » puis décochez « À faire relire ».");
        }
        if (contenu.contains(MARQUEUR_A_COMPLETER)) {
            avertissements.add("Des passages « " + MARQUEUR_A_COMPLETER + " … » restent à remplir (raison sociale, NINEA, adresse…).");
        }
        if (!avertissements.isEmpty()) {
            throw new AvertissementRequisException(avertissements);
        }
    }

    private void appliquer(PageStatique page, PageRequete requete, String contenu) {
        page.setContenu(contenu);
        page.setMetaTitre(vide(requete.metaTitre()));
        page.setMetaDescription(vide(requete.metaDescription()));
        page.setPubliee(requete.publiee());
        page.setARelire(requete.aRelire());
    }

    private static PageLigne ligne(PageStatique p) {
        return new PageLigne(p.getId(), p.getSlug(), p.getTitre(), p.isPubliee(), p.isARelire(), etat(p), p.getDateModification());
    }

    private static PageDetail detail(PageStatique p) {
        return new PageDetail(p.getId(), p.getVersion(), p.getSlug(), p.getTitre(), p.getContenu(), p.getMetaTitre(),
                p.getMetaDescription(), p.isPubliee(), p.isARelire(), etat(p), p.getDateModification());
    }

    private static String etat(PageStatique p) {
        return p.isPubliee() ? "PUBLIEE" : "BROUILLON";
    }

    private static Map<String, Object> instantane(PageStatique p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slug", p.getSlug());
        m.put("titre", p.getTitre());
        m.put("contenu", p.getContenu());
        m.put("metaTitre", p.getMetaTitre());
        m.put("metaDescription", p.getMetaDescription());
        m.put("publiee", p.isPubliee());
        m.put("aRelire", p.isARelire());
        return m;
    }

    private static int longueur(Object texte) {
        return texte == null ? 0 : texte.toString().length();
    }

    private static String lireModele(String slug) {
        try (var flux = new ClassPathResource("contenu/modeles/" + slug + ".html").getInputStream()) {
            return new String(flux.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Modèle de page introuvable : " + slug, e);
        }
    }

    private PageStatique trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Page", String.valueOf(id)));
    }

    private void enregistrer(PageStatique page) {
        try {
            depot.saveAndFlush(page);
        } catch (OptimisticLockingFailureException e) {
            throw conflitConcurrent();
        }
    }

    private void publier(String origine) {
        evenements.publishEvent(new DonneesPubliquesModifiees(origine));
    }

    private static String vide(String texte) {
        return texte == null || texte.isBlank() ? null : texte.strip();
    }

    private static ConflitException conflitConcurrent() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Cette page a été modifiée entre-temps par quelqu'un d'autre : rechargez la page avant de réessayer.");
    }
}
