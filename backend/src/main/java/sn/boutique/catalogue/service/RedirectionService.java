package sn.boutique.catalogue.service;

import java.time.Clock;
import sn.boutique.pack.depot.PackDepot;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.depot.HistoriqueSlugDepot;
import sn.boutique.catalogue.depot.MarqueDepot;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.dto.LienReponse;
import sn.boutique.catalogue.dto.RedirectionReponse;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.HistoriqueSlug;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.contenu.depot.ArticleDepot;
import sn.boutique.contenu.depot.PageStatiqueDepot;
import sn.boutique.contenu.modele.Article;
import sn.boutique.contenu.modele.PageStatique;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Réponse définitive pour une page qui n'existe plus à cette adresse (ADR 0007). L'historique pointe vers
 * l'entité, pas vers le slug suivant : jamais de chaîne de redirections.
 * <ul>
 *   <li>Slug modifié : 301 vers l'adresse actuelle.</li>
 *   <li>Produit masqué temporairement ({@code actif = false}, sans date de retrait) : 404, Google réessaiera.</li>
 *   <li>Produit retiré : 301 vers le premier successeur publié, sinon 410 (avec son rayon pour la page).</li>
 *   <li>Catégorie désactivée : 301 vers la catégorie parente active la plus proche, sinon 410.</li>
 *   <li>Page publiée à cette adresse, inconnue ou chemin invalide : 404 (aucune réponse à appliquer).</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RedirectionService {

    private static final Pattern CHEMIN =
            Pattern.compile("^/(produit|categorie|marque|blog|pack)/([a-z0-9][a-z0-9-]{0,219})/?$");
    /** Page d'installation : service puis zone, chacun éventuellement sous son ancienne adresse. */
    private static final Pattern CHEMIN_INSTALLATION =
            Pattern.compile("^/installation/([a-z0-9][a-z0-9-]{0,149})/([a-z0-9][a-z0-9-]{0,149})/?$");
    /** Page de contenu fixe (CGV, livraison...) : un seul segment a la racine. */
    private static final Pattern CHEMIN_PAGE = Pattern.compile("^/([a-z0-9][a-z0-9-]{0,99})/?$");
    /** Garde-fou contre une boucle de remplaçants saisie par erreur (A → B → A). */
    private static final int SUCCESSEURS_MAX = 10;

    private final HistoriqueSlugDepot historiqueDepot;
    private final ProduitDepot produitDepot;
    private final CategorieDepot categorieDepot;
    private final MarqueDepot marqueDepot;
    private final ArticleDepot articleDepot;
    private final PageStatiqueDepot pageDepot;
    private final PackDepot packDepot;
    private final JdbcClient jdbc;
    private final Clock horloge;

    public RedirectionReponse resoudre(String chemin) {
        Matcher installation = CHEMIN_INSTALLATION.matcher(chemin == null ? "" : chemin);
        if (installation.matches()) {
            return installation(installation.group(1), installation.group(2)).orElseThrow(() -> introuvable(chemin));
        }
        Matcher correspondance = CHEMIN.matcher(chemin == null ? "" : chemin);
        if (!correspondance.matches()) {
            Matcher page = CHEMIN_PAGE.matcher(chemin == null ? "" : chemin);
            if (page.matches()) {
                return page(page.group(1)).orElseThrow(() -> introuvable(chemin));
            }
            throw introuvable(chemin);
        }
        String slug = correspondance.group(2);
        Optional<RedirectionReponse> reponse = switch (correspondance.group(1)) {
            case "produit" -> produit(slug);
            case "categorie" -> categorie(slug);
            case "blog" -> article(slug);
            case "pack" -> pack(slug);
            default -> marque(slug);
        };
        return reponse.orElseThrow(() -> introuvable(chemin));
    }

    /** Ancien slug d'un pack encore en vente : 301. Pack masqué ou hors de ses dates : 404. */
    private Optional<RedirectionReponse> pack(String slug) {
        return packDepot.findBySlug(slug)
                .or(() -> historique(TypeEntiteSlug.PACK, slug).flatMap(packDepot::findById))
                .filter(p -> p.visible(horloge.instant()))
                .flatMap(p -> renomme(p.getSlug(), slug, "/pack/"));
    }

    /**
     * Page d'installation dont le service ou la zone a été renommé : 301 vers la page actuelle. Rien (404) si l'un des deux
     * est inconnu, inactif, ou si la zone ne propose plus l'installation.
     */
    private Optional<RedirectionReponse> installation(String slugService, String slugZone) {
        Optional<String> service = adresseActuelle("prestation", "actif", TypeEntiteSlug.PRESTATION, slugService);
        Optional<String> zone = adresseActuelle("zone_livraison", "actif and installation_disponible", TypeEntiteSlug.ZONE, slugZone);
        if (service.isEmpty() || zone.isEmpty() || (service.get().equals(slugService) && zone.get().equals(slugZone))) {
            return Optional.empty();
        }
        return Optional.of(RedirectionReponse.vers("/installation/" + service.get() + "/" + zone.get()));
    }

    /** Adresse actuelle de l'entité qui porte (ou a porté) ce slug, si elle est encore publiée. */
    private Optional<String> adresseActuelle(String table, String condition, TypeEntiteSlug type, String slug) {
        return jdbc.sql("select slug from " + table + " where " + condition + " and slug is not null and (slug = :s or id = :h)")
                .param("s", slug)
                .param("h", historique(type, slug).orElse(-1L))
                .query(String.class).optional();
    }

    private Optional<RedirectionReponse> produit(String slug) {
        Optional<Produit> trouve = produitDepot.findBySlug(slug)
                .or(() -> historique(TypeEntiteSlug.PRODUIT, slug).flatMap(produitDepot::findById));
        if (trouve.isEmpty()) {
            return Optional.empty();
        }
        Produit produit = trouve.get();
        if (produit.isActif()) {
            return renomme(produit.getSlug(), slug, "/produit/");
        }
        if (!produit.estRetire()) {
            // Masqué temporairement : 404, l'adresse redeviendra valide
            return Optional.empty();
        }
        Produit successeur = successeurPublie(produit);
        if (successeur != null) {
            return Optional.of(RedirectionReponse.vers("/produit/" + successeur.getSlug()));
        }
        Categorie rayon = premiereActive(produit.getCategorie());
        return Optional.of(RedirectionReponse.disparue(produit.getNom(),
                rayon == null ? null : new LienReponse(rayon.getNom(), rayon.getSlug())));
    }

    private Optional<RedirectionReponse> categorie(String slug) {
        Optional<Categorie> trouvee = categorieDepot.findBySlug(slug)
                .or(() -> historique(TypeEntiteSlug.CATEGORIE, slug).flatMap(categorieDepot::findById));
        if (trouvee.isEmpty()) {
            return Optional.empty();
        }
        Categorie categorie = trouvee.get();
        if (categorie.isActif()) {
            return renomme(categorie.getSlug(), slug, "/categorie/");
        }
        Categorie parente = premiereActive(categorie.getParent());
        return Optional.of(parente != null
                ? RedirectionReponse.vers("/categorie/" + parente.getSlug())
                : RedirectionReponse.disparue(categorie.getNom(), null));
    }

    private Optional<RedirectionReponse> marque(String slug) {
        return historique(TypeEntiteSlug.MARQUE, slug)
                .flatMap(marqueDepot::findById)
                .flatMap(marque -> renomme(marque.getSlug(), slug, "/marque/"));
    }

    private Optional<RedirectionReponse> article(String slug) {
        return historique(TypeEntiteSlug.ARTICLE, slug)
                .flatMap(articleDepot::findById)
                .filter(Article::isPublie)
                .flatMap(article -> renomme(article.getSlug(), slug, "/blog/"));
    }

    private Optional<RedirectionReponse> page(String slug) {
        return historique(TypeEntiteSlug.PAGE, slug)
                .flatMap(pageDepot::findById)
                .filter(PageStatique::isPubliee)
                .flatMap(page -> renomme(page.getSlug(), slug, "/"));
    }

    /** 301 si l'adresse demandée est un ancien slug ; rien si c'est déjà l'adresse actuelle. */
    private static Optional<RedirectionReponse> renomme(String actuel, String demande, String prefixe) {
        return actuel.equals(demande) ? Optional.empty() : Optional.of(RedirectionReponse.vers(prefixe + actuel));
    }

    private Optional<Long> historique(TypeEntiteSlug type, String ancienSlug) {
        return historiqueDepot.findByTypeEntiteAndAncienSlug(type, ancienSlug).map(HistoriqueSlug::getEntiteId);
    }

    /** Premier remplaçant publié en suivant la chaîne des retraits (A remplacé par B, lui-même retiré pour C…). */
    private static Produit successeurPublie(Produit produit) {
        Set<Long> vus = new HashSet<>();
        Produit courant = produit.getProduitRemplacant();
        for (int i = 0; courant != null && i < SUCCESSEURS_MAX && vus.add(courant.getId()); i++) {
            if (courant.isActif()) {
                return courant;
            }
            if (!courant.estRetire()) {
                return null;
            }
            courant = courant.getProduitRemplacant();
        }
        return null;
    }

    /** La catégorie elle-même si elle est active, sinon sa parente active la plus proche. */
    private static Categorie premiereActive(Categorie categorie) {
        Categorie courante = categorie;
        for (int i = 0; courante != null && i < SUCCESSEURS_MAX; i++) {
            if (courante.isActif()) {
                return courante;
            }
            courante = courante.getParent();
        }
        return null;
    }

    private static RessourceIntrouvableException introuvable(String chemin) {
        return new RessourceIntrouvableException("Redirection", chemin);
    }
}
