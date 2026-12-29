package sn.boutique.catalogue.service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.depot.HistoriqueSlugDepot;
import sn.boutique.catalogue.depot.MarqueDepot;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.dto.ProduitAdmin;
import sn.boutique.catalogue.dto.ProduitAdmin.CategorieRef;
import sn.boutique.catalogue.dto.ProduitAdmin.Definition;
import sn.boutique.catalogue.dto.ProduitAdmin.Detail;
import sn.boutique.catalogue.dto.ProduitAdmin.DuplicationRequete;
import sn.boutique.catalogue.dto.ProduitAdmin.Ligne;
import sn.boutique.catalogue.dto.ProduitAdmin.MarqueRef;
import sn.boutique.catalogue.dto.ProduitAdmin.ApercuRetrait;
import sn.boutique.catalogue.dto.ProduitAdmin.Page;
import sn.boutique.catalogue.dto.ProduitAdmin.Remplacant;
import sn.boutique.catalogue.dto.ProduitAdmin.Referentiel;
import sn.boutique.catalogue.dto.ProduitAdmin.Requete;
import sn.boutique.catalogue.dto.ProduitAdmin.SkuDuplique;
import sn.boutique.catalogue.dto.ProduitAdmin.ValeurDetail;
import sn.boutique.catalogue.dto.ProduitAdmin.VarianteDetail;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.HistoriqueSlug;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.MediaProduit;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.catalogue.modele.ValeurCaracteristique;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.media.MediaRetire;
import sn.boutique.media.StockageMedia.TypeRessource;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.installation.depot.PrestationDepot;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.texte.Slugs;

/**
 * Produits dans le back-office (6c) : liste, fiche, création en brouillon, modification sous verrou optimiste,
 * publication, retrait, suppression d'un produit jamais commandé et duplication.
 * <p>
 * Le prix et le stock ne passent jamais par ici : prix et publication des variantes par {@link VarianteAdminService},
 * stock par les mouvements de stock. Toute écriture publie {@link DonneesPubliquesModifiees} (caches publics vidés) et relit le
 * produit avant de répondre (ADR 0004 §2 : {@code prixMinimum} et {@code stockTotal} viennent d'un trigger).
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ProduitAdminService {

    static final int LONGUEUR_SLUG = 220;
    private static final int TAILLE_MAX = 100;
    /** Garde-fou contre une chaîne de remplaçants trop longue ou circulaire (même valeur que {@code RedirectionService}). */
    private static final int CHAINE_MAX = 10;
    private static final int REMPLACANTS_MAX = 10;

    /** Résultat d'une modification : la fiche relue et les champs changés (journal avant/après). */
    public record Resultat(Detail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final ProduitDepot produitDepot;
    private final MarqueDepot marqueDepot;
    private final CategorieDepot categorieDepot;
    private final PrestationDepot prestationDepot;
    private final HistoriqueSlugDepot historiqueDepot;
    private final CaracteristiquesAdmin caracteristiques;
    private final EntityManager entityManager;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    // ---------------------------------------------------------------------------------------------- lecture

    @Transactional(readOnly = true)
    public Page lister(String recherche, Long categorieId, Long marqueId, String statut, int page, int taille) {
        int tailleUtile = Math.max(1, Math.min(taille, TAILLE_MAX));
        int pageUtile = Math.max(0, page);
        String motif = motifLike(recherche);
        String condition = """
                 where (cast(:motif as varchar) is null
                        or sans_accents(lower(p.nom)) like sans_accents(lower(cast(:motif as varchar)))
                        or lower(p.slug) like lower(cast(:motif as varchar))
                        or exists (select 1 from variante_produit v where v.produit_id = p.id
                                    and lower(v.sku) like lower(cast(:motif as varchar))))
                   and (cast(:categorie as bigint) is null or p.categorie_id = cast(:categorie as bigint))
                   and (cast(:marque as bigint) is null or p.marque_id = cast(:marque as bigint))
                   and (cast(:statut as varchar) is null
                        or (:statut = 'PUBLIE' and p.actif)
                        or (:statut = 'BROUILLON' and not p.actif and p.date_retrait is null)
                        or (:statut = 'RETIRE' and p.date_retrait is not null)
                        or (:statut = 'PUBLIABLE' and not p.actif and p.date_retrait is null and
                """ + " " + CONDITION_PUBLIABLE + """
                        ))
                """;
        String statutUtile = statut == null || statut.isBlank() ? null : statut.strip().toUpperCase();
        long total = jdbc.sql("select count(*) from produit p" + condition)
                .param("motif", motif).param("categorie", categorieId).param("marque", marqueId)
                .param("statut", statutUtile).query(Long.class).single();
        List<Ligne> lignes = jdbc.sql("""
                        select p.id, p.version, p.slug, p.nom, m.nom as marque, c.nom as categorie, p.actif,
                               (p.date_retrait is not null) as retire, p.prix_minimum, p.stock_total,
                               (select count(*) from variante_produit v where v.produit_id = p.id) as nombre_variantes,
                               (select coalesce(mp.url_miniature, mp.url) from media_produit mp
                                 where mp.produit_id = p.id and mp.principal and mp.type = 'IMAGE' limit 1) as vignette
                          from produit p join marque m on m.id = p.marque_id join categorie c on c.id = p.categorie_id
                        """ + condition + """
                         order by p.date_modification desc, p.id desc
                         limit :limite offset :decalage
                        """)
                .param("motif", motif).param("categorie", categorieId).param("marque", marqueId)
                .param("statut", statutUtile).param("limite", tailleUtile).param("decalage", (long) pageUtile * tailleUtile)
                .query((rs, i) -> new Ligne(rs.getLong("id"), rs.getLong("version"), rs.getString("slug"),
                        rs.getString("nom"), rs.getString("marque"), rs.getString("categorie"), rs.getBoolean("actif"),
                        rs.getBoolean("retire"), (Long) rs.getObject("prix_minimum"),
                        (Integer) rs.getObject("stock_total"), rs.getInt("nombre_variantes"), rs.getString("vignette")))
                .list();
        return new Page(lignes, total, pageUtile, tailleUtile);
    }

    @Transactional(readOnly = true)
    public Detail lire(Long id) {
        return detail(trouver(id));
    }

    @Transactional(readOnly = true)
    public Referentiel referentiel() {
        Map<Long, Categorie> parId = categorieDepot.findAll().stream().collect(Collectors.toMap(Categorie::getId, c -> c));
        List<CategorieRef> categories = parId.values().stream().map(c -> new CategorieRef(c.getId(), c.getNom(),
                c.getParent() == null ? null : c.getParent().getId(), c.isActif(), chemin(c))).sorted(
                Comparator.comparing(CategorieRef::chemin, String.CASE_INSENSITIVE_ORDER)).toList();
        List<MarqueRef> marques = marqueDepot.findAll().stream().map(m -> new MarqueRef(m.getId(), m.getNom()))
                .sorted(Comparator.comparing(MarqueRef::nom, String.CASE_INSENSITIVE_ORDER)).toList();
        return new Referentiel(categories, marques);
    }

    /** Définitions de caractéristiques proposées pour une catégorie (la sienne et celles de ses parents). */
    @Transactional(readOnly = true)
    public List<Definition> definitions(Long categorieId) {
        Categorie categorie = trouverCategorie(categorieId);
        return caracteristiques.applicables(categorie).stream().map(d -> {
            List<String> suggestions = List.of();
            if (d.getType() == sn.boutique.catalogue.modele.TypeCaracteristique.LISTE
                    && (d.getOptions() == null || d.getOptions().isEmpty())) {
                suggestions = jdbc.sql("""
                                select distinct valeur_texte from valeur_caracteristique
                                 where definition_id = :d and valeur_texte is not null order by 1 limit 50
                                """).param("d", d.getId()).query(String.class).list();
            }
            return new Definition(d.getId(), d.getCle(), d.getLibelle(), d.getUnite(), d.getType(), d.getGroupe(),
                    d.getOptions(), !d.getCategorie().getId().equals(categorieId), d.getCategorie().getNom(), suggestions);
        }).toList();
    }

    // ---------------------------------------------------------------------------------------------- écriture

    /** Crée un produit en brouillon (masqué) : il ne devient public qu'avec {@link #publier}. */
    public Resultat creer(Requete requete) {
        Marque marque = trouverMarque(requete.marqueId());
        Categorie categorie = trouverCategorie(requete.categorieId());
        String slug = requete.slug() != null && !requete.slug().isBlank() ? requete.slug()
                : Slugs.depuis(requete.nom(), LONGUEUR_SLUG);
        if (slug.isEmpty()) {
            throw new RegleMetierException("SLUG_VIDE", "Le nom ne permet pas de fabriquer une adresse : saisissez un slug.");
        }
        verifierSlugLibre(slug, null);
        Produit produit = new Produit(requete.nom().strip(), slug, marque, categorie);
        produit.setActif(false);
        appliquer(produit, requete);
        caracteristiques.remplacer(produit, saisies(requete.caracteristiques()), caracteristiques.applicables(categorie));
        produitDepot.saveAndFlush(produit);
        entityManager.refresh(produit);
        evenements.publishEvent(new DonneesPubliquesModifiees("création du produit " + slug));
        log.info("Produit {} créé en brouillon", slug);
        return new Resultat(detail(produit), Map.of(), instantane(produit));
    }

    public Resultat modifier(Long id, Requete requete) {
        Produit produit = trouver(id);
        if (requete.version() == null) {
            throw new RegleMetierException("VERSION_REQUISE",
                    "La version du produit est obligatoire : rechargez la fiche avant de l'enregistrer.");
        }
        if (requete.version() != produit.getVersion()) {
            throw conflitConcurrent();
        }
        Map<String, Object> avant = instantane(produit);
        Marque marque = trouverMarque(requete.marqueId());
        Categorie categorie = trouverCategorie(requete.categorieId());
        boolean categorieChangee = !categorie.getId().equals(produit.getCategorie().getId());
        long versionLue = produit.getVersion();

        if (requete.slug() != null && !requete.slug().isBlank() && !requete.slug().equals(produit.getSlug())) {
            changerSlug(produit, requete.slug());
        }
        produit.setMarque(marque);
        produit.setCategorie(categorie);
        appliquer(produit, requete);
        List<DefinitionCaracteristique> applicables = caracteristiques.applicables(categorie);
        if (requete.caracteristiques() != null) {
            caracteristiques.remplacer(produit, saisies(requete.caracteristiques()), applicables);
        }
        if (categorieChangee) {
            // Y compris les valeurs propres aux variantes, que le formulaire du produit ne remplace pas
            List<String> perimees = caracteristiques.libellesInapplicables(produit, applicables);
            if (!perimees.isEmpty()) {
                throw new RegleMetierException("CARACTERISTIQUE_INAPPLICABLE",
                        "Ces caractéristiques ne s'appliquent pas à la nouvelle catégorie : " + String.join(", ", perimees)
                                + ". Retirez-les avant de changer de catégorie.");
            }
        }
        terminer(produit, versionLue, "produit " + produit.getSlug());
        Map<String, Object> apres = instantane(produit);
        return new Resultat(detail(produit), changes(avant, apres, true), changes(avant, apres, false));
    }

    /** Rend le produit public. Exige une variante active, une image principale et son texte alternatif. */
    public Detail publier(Long id) {
        Produit produit = trouver(id);
        List<String> manques = manques(produit);
        if (!manques.isEmpty()) {
            throw new RegleMetierException("PUBLICATION_INCOMPLETE",
                    "Publication impossible, il manque : " + String.join(" ; ", manques) + ".");
        }
        long version = produit.getVersion();
        produit.remettreEnVente();
        terminer(produit, version, "publication de " + produit.getSlug());
        return detail(produit);
    }

    /** Masque le produit (404 sur le site, aucune redirection). Sans effet s'il est déjà masqué. */
    public Detail masquer(Long id) {
        Produit produit = trouver(id);
        long version = produit.getVersion();
        if (produit.isActif()) {
            produit.setActif(false);
            terminer(produit, version, "masquage de " + produit.getSlug());
        }
        return detail(produit);
    }

    /**
     * Retrait définitif : plus vendu, 301 vers le remplaçant publié s'il y en a un, sinon 410 (ADR 0007).
     * Un produit déjà retiré peut changer de remplaçant : sa date de retrait d'origine est conservée.
     */
    public Detail retirer(Long id, Long remplacantId) {
        Produit produit = trouver(id);
        Produit remplacant = remplacantValide(produit, remplacantId);
        long version = produit.getVersion();
        produit.retirer(produit.estRetire() ? produit.getDateRetrait() : horloge.instant(), remplacant);
        terminer(produit, version, "retrait de " + produit.getSlug());
        return detail(produit);
    }

    /**
     * Contrôle du remplaçant choisi : pas le produit lui-même, pas de chaîne circulaire (le candidat renvoie, de proche
     * en proche, vers ce produit), et un produit publié (un remplaçant masqué ou retiré ne mènerait nulle part).
     */
    private Produit remplacantValide(Produit produit, Long remplacantId) {
        if (remplacantId == null) {
            return null;
        }
        if (remplacantId.equals(produit.getId())) {
            throw new RegleMetierException("REMPLACANT_INVALIDE", "Un produit ne peut pas se remplacer lui-même.");
        }
        Produit candidat = produitDepot.findById(remplacantId).orElseThrow(() -> new RegleMetierException(
                "REMPLACANT_INTROUVABLE", "Le produit remplaçant n° " + remplacantId + " n'existe pas."));
        Set<Long> vus = new HashSet<>();
        Produit courant = candidat.getProduitRemplacant();
        for (int i = 0; courant != null && i < CHAINE_MAX && vus.add(courant.getId()); i++) {
            if (courant.getId().equals(produit.getId())) {
                throw new RegleMetierException("REMPLACANT_CIRCULAIRE", "« " + candidat.getNom()
                        + " » renvoie déjà vers « " + produit.getNom()
                        + " » : choisir ce remplaçant créerait une boucle de redirections.");
            }
            courant = courant.getProduitRemplacant();
        }
        if (!candidat.isActif()) {
            throw new RegleMetierException("REMPLACANT_NON_PUBLIE",
                    "« " + candidat.getNom() + " » n'est pas publié : un remplaçant doit être en vente.");
        }
        return candidat;
    }

    /** Produits publiés qui peuvent remplacer celui-ci (nom, slug ou SKU), sans lui-même ; 2 caractères au moins. */
    @Transactional(readOnly = true)
    public List<Remplacant> rechercherRemplacants(Long id, String recherche) {
        trouver(id);
        if (recherche == null || recherche.strip().length() < 2) {
            return List.of();
        }
        return jdbc.sql("""
                        select p.id, p.slug, p.nom, m.nom as marque, p.prix_minimum,
                               (select coalesce(mp.url_miniature, mp.url) from media_produit mp
                                 where mp.produit_id = p.id and mp.principal and mp.type = 'IMAGE' limit 1) as vignette
                          from produit p join marque m on m.id = p.marque_id
                         where p.actif and p.date_retrait is null and p.id <> :id
                           and (sans_accents(lower(p.nom)) like sans_accents(lower(cast(:motif as varchar)))
                                or lower(p.slug) like lower(cast(:motif as varchar))
                                or exists (select 1 from variante_produit v where v.produit_id = p.id
                                            and lower(v.sku) like lower(cast(:motif as varchar))))
                         order by p.nom, p.id
                         limit :limite
                        """)
                .param("id", id).param("motif", motifLike(recherche)).param("limite", REMPLACANTS_MAX)
                .query((rs, i) -> new Remplacant(rs.getLong("id"), rs.getString("slug"), rs.getString("nom"),
                        rs.getString("marque"), (Long) rs.getObject("prix_minimum"), rs.getString("vignette")))
                .list();
    }

    /** Ce que le retrait donnera sur le site, sans rien enregistrer (mêmes contrôles que {@link #retirer}). */
    @Transactional(readOnly = true)
    public ApercuRetrait apercuRetrait(Long id, Long remplacantId) {
        Produit produit = trouver(id);
        Produit remplacant = remplacantValide(produit, remplacantId);
        int anciennesAdresses = jdbc.sql(
                        "select count(*) from historique_slug where type_entite = 'PRODUIT' and entite_id = :id")
                .param("id", id).query(Integer.class).single();
        int dejaRediriges = jdbc.sql(
                        "select count(*) from produit where produit_remplacant_id = :id and date_retrait is not null")
                .param("id", id).query(Integer.class).single();
        String ancienne = "/produit/" + produit.getSlug();
        String suite = (anciennesAdresses > 0
                ? " Les " + anciennesAdresses + " ancienne(s) adresse(s) de ce produit suivent la même redirection." : "")
                + (dejaRediriges > 0 ? " " + dejaRediriges
                + " produit(s) déjà retiré(s) renvoyaient vers celui-ci : ils suivront la même redirection." : "");
        if (remplacant == null) {
            return new ApercuRetrait(ancienne, anciennesAdresses, 410, null, null, dejaRediriges,
                    "Sans remplaçant, la page répondra « produit retiré » (410) avec un lien vers le rayon « "
                            + produit.getCategorie().getNom() + " »." + suite);
        }
        String cible = "/produit/" + remplacant.getSlug();
        return new ApercuRetrait(ancienne, anciennesAdresses, 301, cible, versRemplacant(remplacant), dejaRediriges,
                "L'adresse " + ancienne + " redirigera définitivement (301) vers " + cible + "." + suite);
    }

    private static Remplacant versRemplacant(Produit p) {
        String vignette = p.getMedias().stream()
                .filter(m -> m.isPrincipal() && m.getType() == TypeMedia.IMAGE)
                .map(m -> m.getUrlMiniature() != null ? m.getUrlMiniature() : m.getUrl())
                .findFirst().orElse(null);
        return new Remplacant(p.getId(), p.getSlug(), p.getNom(), p.getMarque().getNom(), p.getPrixMinimum(), vignette);
    }

    /** Motif {@code like} d'une recherche libre (caractères spéciaux échappés), ou null si elle est vide. */
    private static String motifLike(String recherche) {
        return recherche == null || recherche.isBlank() ? null
                : "%" + recherche.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /**
     * Suppression définitive d'un produit jamais commandé : fiche, variantes, valeurs, médias (fichiers Cloudinary
     * supprimés après la validation de la transaction) et anciens slugs.
     */
    public Map<String, Object> supprimer(Long id) {
        Produit produit = trouver(id);
        if (dejaCommande(produit.getId())) {
            throw new ConflitException("PRODUIT_DEJA_COMMANDE",
                    "Ce produit a déjà été commandé : retirez-le du catalogue plutôt que de le supprimer.");
        }
        List<String> packs = jdbc.sql("""
                        select distinct k.nom from element_pack e
                          join pack k on k.id = e.pack_id
                          join variante_produit v on v.id = e.variante_id
                         where v.produit_id = :id order by k.nom""").param("id", id).query(String.class).list();
        if (!packs.isEmpty()) {
            throw new ConflitException("PRODUIT_DANS_UN_PACK",
                    "Ce produit entre dans le(s) pack(s) %s : retirez-le de ces packs avant de le supprimer."
                            .formatted(String.join(", ", packs)));
        }
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("slug", produit.getSlug());
        resume.put("intitule", produit.getNom());
        resume.put("variantes", produit.getVariantes().size());
        resume.put("medias", produit.getMedias().size());
        for (MediaProduit media : produit.getMedias()) {
            if (media.getIdPublic() != null) {
                evenements.publishEvent(new MediaRetire(media.getIdPublic(),
                        media.getType() == TypeMedia.VIDEO_FICHIER ? TypeRessource.VIDEO : TypeRessource.IMAGE,
                        "suppression du produit " + produit.getSlug()));
            }
        }
        produitDepot.delete(produit);
        produitDepot.flush();
        jdbc.sql("delete from historique_slug where type_entite = 'PRODUIT' and entite_id = :id").param("id", id).update();
        evenements.publishEvent(new DonneesPubliquesModifiees("suppression du produit " + resume.get("slug")));
        log.info("Produit {} supprimé définitivement", resume.get("slug"));
        return resume;
    }

    /**
     * Copie en brouillon : nouveau slug, nouveaux SKU saisis (jamais repris), caractéristiques et descriptions copiées ;
     * ni médias, ni avis, ni stock (variantes à 0, masquées).
     */
    public Detail dupliquer(Long id, DuplicationRequete requete) {
        Produit source = trouver(id);
        String nom = requete.nom() != null && !requete.nom().isBlank() ? requete.nom().strip() : source.getNom() + " (copie)";
        if (nom.length() > 200) {
            throw new RegleMetierException("NOM_TROP_LONG", "Le nom de la copie dépasse 200 caractères.");
        }
        String slug = requete.slug() != null && !requete.slug().isBlank() ? requete.slug()
                : Slugs.depuis(nom, LONGUEUR_SLUG);
        if (slug.isEmpty()) {
            throw new RegleMetierException("SLUG_VIDE", "Le nom ne permet pas de fabriquer une adresse : saisissez un slug.");
        }
        verifierSlugLibre(slug, null);

        Map<Long, String> skuParVariante = new HashMap<>();
        Set<String> vus = new HashSet<>();
        for (SkuDuplique saisie : requete.variantes()) {
            String sku = saisie.sku().strip();
            VarianteAdminService.verifierFormeSku(sku);
            if (!vus.add(sku.toLowerCase())) {
                throw new RegleMetierException("SKU_EN_DOUBLE", "Le SKU « " + sku + " » est saisi deux fois.");
            }
            if (VarianteAdminService.skuExiste(jdbc, sku, null)) {
                throw new ConflitException("SKU_DEJA_UTILISE", "Le SKU « " + sku + " » existe déjà.");
            }
            skuParVariante.put(saisie.varianteId(), sku);
        }
        for (VarianteProduit v : source.getVariantes()) {
            if (!skuParVariante.containsKey(v.getId())) {
                throw new RegleMetierException("SKU_MANQUANT",
                        "Saisissez un nouveau SKU pour la variante « " + v.getLibelle() + " ».");
            }
        }
        if (skuParVariante.size() != source.getVariantes().size()) {
            throw new RegleMetierException("VARIANTE_INCONNUE", "Une variante indiquée n'appartient pas à ce produit.");
        }

        Produit copie = new Produit(nom, slug, source.getMarque(), source.getCategorie());
        copie.setActif(false);
        copie.setDescriptionCourte(source.getDescriptionCourte());
        copie.setDescriptionLongue(source.getDescriptionLongue());
        copie.setEtat(source.getEtat());
        copie.setGarantieMois(source.getGarantieMois());
        copie.setMpn(source.getMpn());
        copie.setMetaTitre(source.getMetaTitre());
        copie.setMetaDescription(source.getMetaDescription());
        copie.setClasseLivraison(source.getClasseLivraison());
        copie.setPrestation(source.getPrestation());
        copie.setInstallationObligatoire(source.isInstallationObligatoire());
        copie.setSurDevis(source.isSurDevis());
        // GTIN : un code-barres identifie un produit réel, il ne se duplique pas
        Map<Long, VarianteProduit> nouvelles = new HashMap<>();
        for (VarianteProduit v : source.getVariantes()) {
            VarianteProduit n = copie.ajouterVariante(skuParVariante.get(v.getId()), v.getLibelle(), v.getPrix(), 0);
            n.setAttributs(new LinkedHashMap<>(v.getAttributs()));
            n.setPrixBarre(v.getPrixBarre());
            n.setSeuilAlerte(v.getSeuilAlerte());
            n.setPoidsGrammes(v.getPoidsGrammes());
            n.setQuantiteMax(v.getQuantiteMax());
            n.setMpn(v.getMpn());
            n.setClasseLivraison(v.getClasseLivraison());
            // Même installation par puissance que l'original : un brouillon masqué, réglages recopiés tels quels
            n.setPrestation(v.getPrestation());
            n.setSansInstallation(v.isSansInstallation());
            n.setActif(false);
            nouvelles.put(v.getId(), n);
        }
        for (ValeurCaracteristique v : source.getCaracteristiques()) {
            if (v.getVariante() == null) {
                copierValeur(copie.ajouterCaracteristique(v.getDefinition()), v);
            }
        }
        // Les valeurs propres à une variante exigent la variante déjà en base (voir Produit#ajouterCaracteristique)
        produitDepot.saveAndFlush(copie);
        for (ValeurCaracteristique v : source.getCaracteristiques()) {
            if (v.getVariante() != null) {
                ValeurCaracteristique n = copie.ajouterCaracteristique(v.getDefinition());
                n.setVariante(nouvelles.get(v.getVariante().getId()));
                copierValeur(n, v);
            }
        }
        produitDepot.saveAndFlush(copie);
        entityManager.refresh(copie);
        evenements.publishEvent(new DonneesPubliquesModifiees("duplication de " + source.getSlug() + " en " + slug));
        return detail(copie);
    }

    // ---------------------------------------------------------------------------------------------- aides

    /**
     * Traduction SQL de {@link #manques} (filtre « Brouillons publiables ») : une variante active, une image principale avec
     * son texte alternatif, une catégorie active, une classe de livraison pour chaque variante en vente. Un test vérifie
     * que les deux règles disent la même chose.
     */
    static final String CONDITION_PUBLIABLE = """
            exists (select 1 from variante_produit v where v.produit_id = p.id and v.actif)
            and exists (select 1 from media_produit m where m.produit_id = p.id and m.type = 'IMAGE' and m.principal
                        and m.texte_alternatif is not null and btrim(m.texte_alternatif) <> '')
            and exists (select 1 from categorie c2 where c2.id = p.categorie_id and c2.actif)
            and not exists (select 1 from variante_produit v where v.produit_id = p.id and v.actif
                            and coalesce(v.classe_livraison, p.classe_livraison) is null)
            """;

    /** Conditions de publication encore manquantes (liste vide : le produit est publiable). */
    public static List<String> manques(Produit produit) {
        List<String> manques = new ArrayList<>();
        if (produit.getVariantes().stream().noneMatch(VarianteProduit::isActif)) {
            manques.add("au moins une variante active (avec son prix)");
        }
        Optional<MediaProduit> principale = produit.getMedias().stream()
                .filter(m -> m.getType() == TypeMedia.IMAGE && m.isPrincipal()).findFirst();
        if (principale.isEmpty()) {
            manques.add("une image principale");
        } else if (principale.get().getTexteAlternatif() == null || principale.get().getTexteAlternatif().isBlank()) {
            manques.add("le texte alternatif de l'image principale");
        }
        if (!produit.getCategorie().isActif()) {
            manques.add("une catégorie active");
        }
        if (produit.getVariantes().stream().anyMatch(v -> v.isActif() && v.classeLivraisonEffective() == null)
                || produit.getClasseLivraison() == null && produit.getVariantes().stream().noneMatch(VarianteProduit::isActif)) {
            manques.add("la classe de livraison (sur le produit, ou sur chaque variante en vente)");
        }
        return manques;
    }

    private boolean dejaCommande(Long produitId) {
        return Boolean.TRUE.equals(jdbc.sql("""
                        -- type-ligne: produit
                        select exists (select 1 from ligne_commande lc join variante_produit v on v.id = lc.variante_id
                                        where lc.type = 'PRODUIT' and v.produit_id = :id)
                        """).param("id", produitId).query(Boolean.class).single());
    }

    private void appliquer(Produit produit, Requete requete) {
        produit.setNom(requete.nom().strip());
        produit.setDescriptionCourte(vide(requete.descriptionCourte()));
        produit.setDescriptionLongue(requete.descriptionLongue());
        produit.setEtat(requete.etat());
        produit.setGarantieMois(requete.garantieMois() == null ? 0 : requete.garantieMois());
        String gtin = vide(requete.gtin());
        // Vérifié seulement s'il change : une ancienne saisie en double n'empêche pas d'enregistrer la fiche
        if (!Objects.equals(gtin, produit.getGtin())) {
            RegleGtin.verifierLibre(jdbc, gtin, produit.getId());
        }
        produit.setGtin(gtin);
        produit.setMpn(vide(requete.mpn()));
        produit.setMisEnAvant(Boolean.TRUE.equals(requete.misEnAvant()));
        produit.setMetaTitre(vide(requete.metaTitre()));
        produit.setMetaDescription(vide(requete.metaDescription()));
        // Absente de la requête : inchangée (un produit publié ne doit pas la perdre par un formulaire partiel)
        if (requete.classeLivraison() != null) {
            produit.setClasseLivraison(requete.classeLivraison());
        }
        appliquerInstallation(produit, requete);
    }

    /** La prestation d'installation du produit et son caractère obligatoire (remplacement complet, comme la fiche). */
    private void appliquerInstallation(Produit produit, Requete requete) {
        Prestation prestation = null;
        if (requete.prestationId() != null) {
            prestation = prestationDepot.findById(requete.prestationId())
                    .orElseThrow(() -> new RessourceIntrouvableException("Prestation", requete.prestationId()));
            if (!prestation.isActif() && !prestation.equals(produit.getPrestation())) {
                throw new RegleMetierException("PRESTATION_INACTIVE",
                        "La prestation « %s » est désactivée : choisissez-en une autre.".formatted(prestation.getNom()));
            }
            ReglageInstallationVariante.verifierCategorie(prestation, produit.getCategorie());
        }
        boolean obligatoire = Boolean.TRUE.equals(requete.installationObligatoire());
        if (obligatoire && prestation == null) {
            throw new RegleMetierException("INSTALLATION_OBLIGATOIRE_SANS_PRESTATION",
                    "Pour rendre l'installation obligatoire, choisissez d'abord la prestation d'installation.");
        }
        produit.setPrestation(prestation);
        produit.setInstallationObligatoire(obligatoire);
        for (VarianteProduit variante : produit.getVariantes()) {
            // Une prestation propre à une variante suit aussi la catégorie du produit (qui a pu changer)
            if (variante.getPrestation() != null) {
                ReglageInstallationVariante.verifierCategorie(variante.getPrestation(), produit.getCategorie());
            }
            // Obligatoire : chaque variante doit garder une installation active (jamais vendue sans par erreur)
            ReglageInstallationVariante.verifierObligatoire(produit, variante);
        }
        // Absent de la requête : on ne touche pas au réglage
        if (requete.surDevis() != null) {
            produit.setSurDevis(requete.surDevis());
        }
    }

    /** Enregistre, fait monter la version si rien n'a changé dans la ligne du produit, relit et signale. */
    private void terminer(Produit produit, long versionLue, String origine) {
        produitDepot.saveAndFlush(produit);
        if (produit.getVersion() == versionLue) {
            // Seules des collections (valeurs de caractéristiques) ont changé : la version doit monter quand même,
            // sinon un second formulaire ouvert avant cette modification passerait le contrôle. La condition sur la
            // version lue écarte une écriture concurrente survenue entre-temps.
            int lignes = jdbc.sql("update produit set version = version + 1 where id = :id and version = :version")
                    .param("id", produit.getId()).param("version", versionLue).update();
            if (lignes == 0) {
                throw conflitConcurrent();
            }
        }
        entityManager.refresh(produit);
        evenements.publishEvent(new DonneesPubliquesModifiees(origine));
    }

    private void changerSlug(Produit produit, String nouveau) {
        verifierSlugLibre(nouveau, produit.getId());
        String ancien = produit.getSlug();
        boolean avaitEtePublie = produit.isActif() || produit.estRetire()
                || produit.getVariantes().stream().anyMatch(VarianteProduit::isDejaPubliee);
        if (avaitEtePublie && historiqueDepot.findByTypeEntiteAndAncienSlug(TypeEntiteSlug.PRODUIT, ancien).isEmpty()) {
            historiqueDepot.save(new HistoriqueSlug(TypeEntiteSlug.PRODUIT, ancien, produit.getId()));
        }
        // Le nouveau slug redevient l'adresse courante : il ne doit plus servir d'ancien slug (retour en arrière)
        historiqueDepot.findByTypeEntiteAndAncienSlug(TypeEntiteSlug.PRODUIT, nouveau).ifPresent(historiqueDepot::delete);
        produit.setSlug(nouveau);
    }

    @org.springframework.transaction.annotation.Transactional(noRollbackFor = {sn.boutique.noyau.erreur.RegleMetierException.class,
            sn.boutique.noyau.erreur.ConflitException.class})
    void verifierSlugLibre(String slug, Long produitId) {
        Optional<Produit> pris = produitDepot.findBySlug(slug);
        if (pris.isPresent() && !pris.get().getId().equals(produitId)) {
            throw new ConflitException("SLUG_DEJA_UTILISE", "L'adresse « " + slug + " » est déjà celle d'un autre produit.");
        }
        historiqueDepot.findByTypeEntiteAndAncienSlug(TypeEntiteSlug.PRODUIT, slug).ifPresent(h -> {
            if (!h.getEntiteId().equals(produitId)) {
                throw new ConflitException("SLUG_DEJA_UTILISE",
                        "L'adresse « " + slug + " » redirige déjà vers un autre produit (ancien nom).");
            }
        });
    }

    private static void copierValeur(ValeurCaracteristique cible, ValeurCaracteristique source) {
        cible.setValeurTexte(source.getValeurTexte());
        cible.setValeurNombre(source.getValeurNombre());
        cible.setValeurBooleen(source.getValeurBooleen());
    }

    private static ConflitException conflitConcurrent() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Ce produit a été modifié par quelqu'un d'autre depuis l'ouverture du formulaire. Rechargez la fiche pour "
                        + "voir ses changements, puis refaites votre correction : rien n'a été enregistré.");
    }

    private static List<CaracteristiquesAdmin.Saisie> saisies(List<ProduitAdmin.ValeurRequete> valeurs) {
        return valeurs == null ? List.of()
                : valeurs.stream().map(v -> new CaracteristiquesAdmin.Saisie(v.definitionId(), v.valeur())).toList();
    }

    private static String vide(String texte) {
        return texte == null || texte.isBlank() ? null : texte.strip();
    }

    private Produit trouver(Long id) {
        return produitDepot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Produit", String.valueOf(id)));
    }

    private Marque trouverMarque(Long id) {
        return marqueDepot.findById(id).orElseThrow(
                () -> new RegleMetierException("MARQUE_INCONNUE", "La marque n° " + id + " n'existe pas."));
    }

    private Categorie trouverCategorie(Long id) {
        return categorieDepot.findById(id).orElseThrow(
                () -> new RegleMetierException("CATEGORIE_INCONNUE", "La catégorie n° " + id + " n'existe pas."));
    }

    private static String chemin(Categorie categorie) {
        List<String> noms = new ArrayList<>();
        for (Categorie c = categorie; c != null; c = c.getParent()) {
            noms.addFirst(c.getNom());
        }
        return String.join(" › ", noms);
    }

    Detail detail(Produit p) {
        Set<Long> ids = p.getVariantes().stream().map(VarianteProduit::getId).collect(Collectors.toSet());
        Set<Long> commandees = ids.isEmpty() ? Set.of() : new HashSet<>(jdbc
                // type-ligne: produit
                .sql("select distinct variante_id from ligne_commande where type = 'PRODUIT' and variante_id in (:ids)").param("ids", ids)
                .query(Long.class).list());
        List<VarianteDetail> variantes = p.getVariantes().stream().sorted(Comparator.comparing(VarianteProduit::getId))
                .map(v -> {
                    boolean commandee = commandees.contains(v.getId());
                    String raison = v.isDejaPubliee() ? "déjà publiée" : commandee ? "déjà commandée" : null;
                    return new VarianteDetail(v.getId(), v.getSku(), v.getLibelle(), v.getAttributs(), v.getPrix(),
                            v.getPrixBarre(), v.getStock(), v.getSeuilAlerte(), v.getPoidsGrammes(), v.getQuantiteMax(),
                            v.isActif(), raison != null, raison, v.getGtin(), v.getMpn(),
                            p.getCaracteristiques().stream().filter(c -> CaracteristiquesAdmin.estPortee(c, v))
                                    .map(c -> new ValeurDetail(c.getDefinition().getId(), MiseEnFormeCatalogue.valeurBrute(c)))
                                    .toList(), v.getClasseLivraison(),
                            new ProduitAdmin.InstallationVariante(v.isSansInstallation() ? ReglageInstallationVariante.AUCUNE
                                    : v.getPrestation() == null ? ReglageInstallationVariante.PRODUIT : "PRESTATION",
                                    v.getPrestation() == null ? null : v.getPrestation().getId(), v.prestationActive() != null),
                            v.isSurCommande(), v.getDelaiSurCommandeJours());
                }).toList();
        List<ValeurDetail> valeurs = p.getCaracteristiques().stream().filter(v -> v.getVariante() == null)
                .map(v -> new ValeurDetail(v.getDefinition().getId(), MiseEnFormeCatalogue.valeurBrute(v))).toList();
        int images = (int) p.getMedias().stream().filter(m -> m.getType() == TypeMedia.IMAGE).count();
        return new Detail(p.getId(), p.getVersion(), p.getSlug(), p.getNom(), p.isActif(), p.estRetire(),
                p.getDateRetrait(), p.getProduitRemplacant() == null ? null : p.getProduitRemplacant().getId(),
                p.getMarque().getId(), p.getCategorie().getId(), p.getDescriptionCourte(), p.getDescriptionLongue(),
                p.getEtat(), p.getGarantieMois(), p.getGtin(), p.getMpn(), p.isMisEnAvant(), p.getMetaTitre(),
                p.getMetaDescription(), p.getPrixMinimum(), p.getStockTotal(), variantes, valeurs, images, manques(p),
                dejaCommande(p.getId()), p.getClasseLivraison(),
                p.getPrestation() == null ? null : p.getPrestation().getId(), p.isInstallationObligatoire(), p.isSurDevis());
    }

    /** Champs de la fiche pour le journal : « intitule » et non « nom », que le journal masque comme donnée personnelle. */
    static Map<String, Object> instantane(Produit p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("intitule", p.getNom());
        m.put("slug", p.getSlug());
        m.put("marqueId", p.getMarque().getId());
        m.put("categorieId", p.getCategorie().getId());
        m.put("descriptionCourte", p.getDescriptionCourte());
        m.put("descriptionLongueCaracteres", p.getDescriptionLongue() == null ? 0 : p.getDescriptionLongue().length());
        m.put("etat", p.getEtat().name());
        m.put("garantieMois", p.getGarantieMois());
        m.put("gtin", p.getGtin());
        m.put("mpn", p.getMpn());
        m.put("misEnAvant", p.isMisEnAvant());
        m.put("metaTitre", p.getMetaTitre());
        m.put("metaDescription", p.getMetaDescription());
        m.put("classeLivraison", p.getClasseLivraison() == null ? null : p.getClasseLivraison().name());
        m.put("prestationId", p.getPrestation() == null ? null : p.getPrestation().getId());
        m.put("installationObligatoire", p.isInstallationObligatoire());
        m.put("surDevis", p.isSurDevis());
        Map<Long, String> valeurs = new TreeMap<>();
        p.getCaracteristiques().stream().filter(v -> v.getVariante() == null)
                .forEach(v -> valeurs.put(v.getDefinition().getId(), MiseEnFormeCatalogue.valeurBrute(v)));
        m.put("caracteristiques", valeurs.toString());
        return m;
    }

    private static Map<String, Object> changes(Map<String, Object> avant, Map<String, Object> apres, boolean cote) {
        Map<String, Object> resultat = new LinkedHashMap<>();
        for (String cle : apres.keySet()) {
            if (!Objects.equals(avant.get(cle), apres.get(cle))) {
                resultat.put(cle, cote ? avant.get(cle) : apres.get(cle));
            }
        }
        return resultat;
    }
}
