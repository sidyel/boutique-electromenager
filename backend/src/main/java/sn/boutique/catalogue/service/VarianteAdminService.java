package sn.boutique.catalogue.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.depot.VarianteProduitDepot;
import sn.boutique.catalogue.dto.ModificationVarianteRequete;
import sn.boutique.catalogue.dto.ProduitAdminResumeReponse;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.ClasseLivraison;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import tools.jackson.databind.JsonNode;

/**
 * Variantes dans le back-office : prix et publication (administration seulement), création, libellé, attributs, poids,
 * seuil d'alerte et SKU. Le stock ne se modifie jamais ici : il passe par les mouvements de stock (6d).
 * <p>
 * Le SKU sert d'identifiant dans les flux Google et Meta, les événements publicitaires et les factures : il ne peut
 * changer que tant que la variante n'a jamais été commandée ni publiée.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class VarianteAdminService {

    private static final Pattern FORME_SKU = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
    private static final long PRIX_MAX = 1_000_000_000L;
    private static final Set<String> CHAMPS_PRIX = Set.of("prix", "prixBarre", "actif");
    private static final Set<String> CHAMPS_LIBRES = Set.of("sku", "libelle", "attributs", "seuilAlerte", "poidsGrammes",
            "quantiteMax", "gtin", "mpn", "caracteristiques", "classeLivraison",
            // Contrôlé à part : réservé à l'administration seulement s'il change (ReglageInstallationVariante)
            "installation");
    private static final Pattern FORME_GTIN = Pattern.compile("^[0-9]{8,14}$");

    private final VarianteProduitDepot varianteDepot;
    private final ProduitDepot produitDepot;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher evenements;
    private final JdbcClient jdbc;
    private final CaracteristiquesAdmin caracteristiques;
    private final ReglageInstallationVariante installation;

    public ProduitAdminResumeReponse modifier(Long id, ModificationVarianteRequete requete) {
        VarianteProduit variante = varianteDepot.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Variante", String.valueOf(id)));
        Produit produit = variante.getProduit();
        appliquerPrixEtEtat(variante, produit, requete.getPrix(), requete.getPrixBarre(), requete.isPrixBarreFourni(),
                requete.getActif());
        return enregistrer(variante, produit);
    }

    /**
     * Crée une variante (masquée, stock à 0) : prix obligatoire, donc réservé à l'administration (règle de route).
     * Corps JSON : sku, libelle, prix obligatoires ; attributs, prixBarre, seuilAlerte, poidsGrammes, quantiteMax, gtin,
     * mpn, actif, installation (sinon celle du produit).
     */
    public ProduitAdminResumeReponse creer(Long produitId, JsonNode corps) {
        Produit produit = produitDepot.findById(produitId)
                .orElseThrow(() -> new RessourceIntrouvableException("Produit", String.valueOf(produitId)));
        Set<String> permis = Set.of("sku", "libelle", "attributs", "seuilAlerte", "poidsGrammes", "quantiteMax", "gtin",
                "mpn", "prix", "prixBarre", "actif", "caracteristiques", "classeLivraison", "installation");
        verifierChamps(corps, permis);
        String sku = texteObligatoire(corps, "sku", 64).strip();
        verifierFormeSku(sku);
        if (skuExiste(jdbc, sku, null)) {
            throw new ConflitException("SKU_DEJA_UTILISE", "Le SKU « " + sku + " » existe déjà.");
        }
        long prix = entier(corps, "prix", true, 1, PRIX_MAX);
        VarianteProduit variante = produit.ajouterVariante(sku, texteObligatoire(corps, "libelle", 150).strip(), prix, 0);
        variante.setActif(false);
        appliquerAutresChamps(variante, corps, false);
        appliquerPrixEtEtat(variante, produit, null, corps.has("prixBarre") && !corps.get("prixBarre").isNull()
                        ? entier(corps, "prixBarre", false, 1, PRIX_MAX) : null,
                corps.has("prixBarre"), corps.has("actif") ? corps.get("actif").asBoolean() : null);
        if (corps.has("caracteristiques")) {
            // Une valeur propre à une variante exige la variante déjà en base
            varianteDepot.saveAndFlush(variante);
            appliquerCaracteristiques(variante, produit, corps.get("caracteristiques"));
        }
        if (corps.has("installation")) {
            // Journalisée avec son identifiant : la variante d'abord en base
            varianteDepot.saveAndFlush(variante);
            installation.appliquer(variante, installation.depuisJson(corps.get("installation")), true, true);
        }
        return enregistrer(variante, produit);
    }

    /**
     * Modification partielle : seuls les champs présents changent. Prix, prix barré et publication exigent
     * l'administration ({@code administration}) ; le stock est refusé.
     */
    public ProduitAdminResumeReponse mettreAJour(Long produitId, Long varianteId, JsonNode corps, boolean administration) {
        VarianteProduit variante = varianteDepot.findById(varianteId)
                .orElseThrow(() -> new RessourceIntrouvableException("Variante", String.valueOf(varianteId)));
        Produit produit = variante.getProduit();
        if (!produit.getId().equals(produitId)) {
            throw new RessourceIntrouvableException("Variante", String.valueOf(varianteId));
        }
        if (corps.has("stock")) {
            throw new RegleMetierException("STOCK_NON_MODIFIABLE",
                    "Le stock ne se modifie pas ici : utilisez les mouvements de stock.");
        }
        verifierChamps(corps, union(CHAMPS_LIBRES, CHAMPS_PRIX));
        boolean touchePrix = CHAMPS_PRIX.stream().anyMatch(corps::has);
        if (touchePrix && !administration) {
            throw new AccessDeniedException("Le prix et la publication d'une variante sont réservés à l'administration.");
        }
        if (corps.has("sku")) {
            changerSku(variante, texteObligatoire(corps, "sku", 64).strip());
        }
        appliquerAutresChamps(variante, corps, true);
        if (touchePrix) {
            appliquerPrixEtEtat(variante, produit, corps.has("prix") ? entier(corps, "prix", true, 1, PRIX_MAX) : null,
                    corps.has("prixBarre") && !corps.get("prixBarre").isNull()
                            ? entier(corps, "prixBarre", false, 1, PRIX_MAX) : null,
                    corps.has("prixBarre"), corps.has("actif") ? booleen(corps, "actif") : null);
        }
        if (corps.has("caracteristiques")) {
            appliquerCaracteristiques(variante, produit, corps.get("caracteristiques"));
        }
        if (corps.has("installation")) {
            installation.appliquer(variante, installation.depuisJson(corps.get("installation")), administration, true);
        }
        return enregistrer(variante, produit);
    }

    /** Le SKU est-il figé (variante déjà publiée ou déjà commandée) ? Renvoie la raison, ou {@code null}. */
    public String raisonSkuFige(VarianteProduit variante) {
        if (variante.isDejaPubliee()) {
            return "déjà publiée";
        }
        boolean commandee = Boolean.TRUE.equals(jdbc
                // type-ligne: produit
                .sql("select exists (select 1 from ligne_commande where type = 'PRODUIT' and variante_id = :id)").param("id", variante.getId())
                .query(Boolean.class).single());
        return commandee ? "déjà commandée" : null;
    }

    /** Change le SKU si la règle le permet (utilisé aussi par l'import CSV) ; 422 explicite sinon. */
    @org.springframework.transaction.annotation.Transactional(noRollbackFor = {sn.boutique.noyau.erreur.RegleMetierException.class,
            sn.boutique.noyau.erreur.ConflitException.class})
    public void changerSku(VarianteProduit variante, String nouveau) {
        if (nouveau.equals(variante.getSku())) {
            return;
        }
        String raison = raisonSkuFige(variante);
        if (raison != null) {
            throw new RegleMetierException("SKU_FIGE",
                    "Le SKU « " + variante.getSku() + " » ne peut plus changer : cette variante est " + raison
                            + ". Il sert d'identifiant dans les flux Google et Meta, le suivi publicitaire et les factures. "
                            + "Créez une nouvelle variante à la place.");
        }
        verifierFormeSku(nouveau);
        if (skuExiste(jdbc, nouveau, variante.getId())) {
            throw new ConflitException("SKU_DEJA_UTILISE", "Le SKU « " + nouveau + " » existe déjà.");
        }
        variante.setSku(nouveau);
    }

    public static void verifierFormeSku(String sku) {
        if (!FORME_SKU.matcher(sku).matches()) {
            throw new RegleMetierException("SKU_INVALIDE",
                    "Le SKU « " + sku + " » est invalide : lettres, chiffres, point, tiret et tiret bas, 64 caractères au plus.");
        }
    }

    public static boolean skuExiste(JdbcClient jdbc, String sku, Long sauf) {
        return Boolean.TRUE.equals(jdbc.sql("""
                        select exists (select 1 from variante_produit
                                        where lower(sku) = lower(:sku) and (cast(:sauf as bigint) is null or id <> :sauf))
                            -- un pack a sa propre référence : jamais celle d'une variante (mêmes flux, mêmes événements)
                            or exists (select 1 from pack where lower(sku) = lower(:sku))
                        """).param("sku", sku).param("sauf", sauf).query(Boolean.class).single());
    }

    // -------------------------------------------------------------------------------------------------

    private void appliquerPrixEtEtat(VarianteProduit variante, Produit produit, Long prix, Long prixBarre,
                                     boolean prixBarreFourni, Boolean actif) {
        if (prix != null) {
            variante.setPrix(prix);
        }
        if (prixBarreFourni) {
            variante.setPrixBarre(prixBarre);
        }
        if (variante.getPrixBarre() != null && variante.getPrixBarre() <= variante.getPrix()) {
            throw new RegleMetierException("PRIX_BARRE_INVALIDE",
                    "Le prix barré (%d FCFA) doit être supérieur au prix (%d FCFA)."
                            .formatted(variante.getPrixBarre(), variante.getPrix()));
        }
        if (Boolean.FALSE.equals(actif) && variante.isActif() && produit.isActif()
                && produit.getVariantes().stream().noneMatch(autre -> autre != variante && autre.isActif())) {
            throw new RegleMetierException("DERNIERE_VARIANTE_ACTIVE",
                    "C'est la dernière variante active d'un produit publié : désactiver d'abord le produit.");
        }
        if (actif != null) {
            variante.setActif(actif);
        }
    }

    private void appliquerAutresChamps(VarianteProduit variante, JsonNode corps, boolean libelleAussi) {
        if (libelleAussi && corps.has("libelle")) {
            variante.setLibelle(texteObligatoire(corps, "libelle", 150).strip());
        }
        if (corps.has("attributs")) {
            variante.setAttributs(attributs(corps.get("attributs")));
        }
        if (corps.has("seuilAlerte")) {
            variante.setSeuilAlerte((int) entier(corps, "seuilAlerte", true, 0, 100_000));
        }
        if (corps.has("poidsGrammes")) {
            variante.setPoidsGrammes(corps.get("poidsGrammes").isNull() ? null
                    : (int) entier(corps, "poidsGrammes", false, 0, 1_000_000));
        }
        if (corps.has("quantiteMax")) {
            variante.setQuantiteMax(corps.get("quantiteMax").isNull() ? null
                    : (int) entier(corps, "quantiteMax", false, 1, 10_000));
        }
        if (corps.has("gtin")) {
            String gtin = texteFacultatif(corps, "gtin", 14);
            if (gtin != null && !FORME_GTIN.matcher(gtin).matches()) {
                throw new RegleMetierException("GTIN_INVALIDE", "Le GTIN compte de 8 à 14 chiffres.");
            }
            if (!java.util.Objects.equals(gtin, variante.getGtin())) {
                RegleGtin.verifierLibre(jdbc, gtin, variante.getProduit().getId());
                variante.setGtin(gtin);
            }
        }
        if (corps.has("mpn")) {
            variante.setMpn(texteFacultatif(corps, "mpn", 70));
        }
        if (corps.has("classeLivraison")) {
            String classe = texteFacultatif(corps, "classeLivraison", 20);
            variante.setClasseLivraison(classe == null ? null : ClasseLivraison.depuis(classe).orElseThrow(
                    () -> new RegleMetierException("CLASSE_LIVRAISON_INVALIDE", "Classe de livraison inconnue : « " + classe + " ».")));
        }
    }

    /** Une variante en vente d'un produit publié garde toujours une classe de livraison. */
    public static void exigerClasseLivraison(Produit produit, VarianteProduit variante) {
        if (produit.isActif() && variante.isActif() && variante.classeLivraisonEffective() == null) {
            throw new RegleMetierException("CLASSE_LIVRAISON_REQUISE", "La variante « " + variante.getLibelle()
                    + " » est en vente sur un produit publié : indiquez sa classe de livraison, ou celle du produit.");
        }
    }

    /** {@code [{"definitionId": 12, "valeur": "1,5"}]} : remplace toutes les valeurs propres à la variante. */
    private void appliquerCaracteristiques(VarianteProduit variante, Produit produit, JsonNode noeud) {
        if (noeud == null || !noeud.isArray() || noeud.size() > 100) {
            throw new RegleMetierException("CARACTERISTIQUE_INVALIDE",
                    "Les caractéristiques de la variante doivent être une liste de 100 valeurs au plus.");
        }
        java.util.List<CaracteristiquesAdmin.Saisie> saisies = new java.util.ArrayList<>();
        for (JsonNode element : noeud) {
            JsonNode definition = element.get("definitionId");
            JsonNode valeur = element.get("valeur");
            if (definition == null || !definition.isIntegralNumber()
                    || valeur != null && !valeur.isNull() && !valeur.isString()) {
                throw new RegleMetierException("CARACTERISTIQUE_INVALIDE",
                        "Chaque caractéristique donne « definitionId » (nombre) et « valeur » (texte).");
            }
            saisies.add(new CaracteristiquesAdmin.Saisie(definition.asLong(),
                    valeur == null || valeur.isNull() ? null : valeur.asString()));
        }
        caracteristiques.remplacer(produit, variante, saisies, caracteristiques.applicables(produit.getCategorie()));
        // Écrit avant la relecture du produit (trigger des agrégats), qui effacerait un changement encore en mémoire
        entityManager.flush();
    }

    private ProduitAdminResumeReponse enregistrer(VarianteProduit variante, Produit produit) {
        exigerClasseLivraison(produit, variante);
        // prixMinimum et stockTotal sont recalculés par un trigger à l'écriture de la variante : le produit
        // chargé garde les anciennes valeurs tant qu'il n'est pas relu (ADR 0004 §2)
        varianteDepot.saveAndFlush(variante);
        entityManager.refresh(produit);
        evenements.publishEvent(new DonneesPubliquesModifiees("variante " + variante.getSku()));
        return ProduitAdminResumeReponse.depuis(produit);
    }

    private static Map<String, String> attributs(JsonNode noeud) {
        if (noeud == null || !noeud.isObject()) {
            throw new RegleMetierException("ATTRIBUTS_INVALIDES", "Les attributs doivent être un objet {\"couleur\": \"Gris\"}.");
        }
        Map<String, String> attributs = new LinkedHashMap<>();
        noeud.properties().forEach(entree -> {
            String cle = entree.getKey().strip();
            JsonNode valeur = entree.getValue();
            if (cle.isEmpty() || cle.length() > 40 || !valeur.isString() || valeur.asString().isBlank()
                    || valeur.asString().length() > 100) {
                throw new RegleMetierException("ATTRIBUTS_INVALIDES",
                        "Attribut « " + cle + " » invalide : un nom (40 caractères) et une valeur texte (100 caractères).");
            }
            attributs.put(cle, valeur.asString().strip());
        });
        if (attributs.size() > 20) {
            throw new RegleMetierException("ATTRIBUTS_INVALIDES", "20 attributs au plus par variante.");
        }
        return attributs;
    }

    private static void verifierChamps(JsonNode corps, Set<String> permis) {
        if (corps == null || !corps.isObject()) {
            throw new RegleMetierException("CORPS_INVALIDE", "Le corps de la requête doit être un objet JSON.");
        }
        corps.properties().forEach(entree -> {
            if (!permis.contains(entree.getKey())) {
                throw new RegleMetierException("CHAMP_INCONNU", "Champ inconnu : « " + entree.getKey() + " ».");
            }
        });
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> tous = new java.util.HashSet<>(a);
        tous.addAll(b);
        return tous;
    }

    private static String texteObligatoire(JsonNode corps, String champ, int max) {
        JsonNode noeud = corps.get(champ);
        if (noeud == null || !noeud.isString() || noeud.asString().isBlank()) {
            throw new RegleMetierException("CHAMP_REQUIS", "Le champ « " + champ + " » est obligatoire.");
        }
        if (noeud.asString().strip().length() > max) {
            throw new RegleMetierException("CHAMP_TROP_LONG", "Le champ « " + champ + " » dépasse " + max + " caractères.");
        }
        return noeud.asString();
    }

    /** Texte facultatif : {@code null} ou vide = valeur retirée. */
    private static String texteFacultatif(JsonNode corps, String champ, int max) {
        JsonNode noeud = corps.get(champ);
        if (noeud.isNull() || noeud.isString() && noeud.asString().isBlank()) {
            return null;
        }
        return texteObligatoire(corps, champ, max).strip();
    }

    private static long entier(JsonNode corps, String champ, boolean obligatoire, long min, long max) {
        JsonNode noeud = corps.get(champ);
        if (noeud == null || noeud.isNull()) {
            if (obligatoire) {
                throw new RegleMetierException("CHAMP_REQUIS", "Le champ « " + champ + " » est obligatoire.");
            }
            return 0;
        }
        if (!noeud.isIntegralNumber()) {
            throw new RegleMetierException("CHAMP_INVALIDE", "Le champ « " + champ + " » doit être un nombre entier.");
        }
        long valeur = noeud.asLong();
        if (valeur < min || valeur > max) {
            throw new RegleMetierException("CHAMP_INVALIDE",
                    "Le champ « " + champ + " » doit être compris entre " + min + " et " + max + ".");
        }
        return valeur;
    }

    private static Boolean booleen(JsonNode corps, String champ) {
        JsonNode noeud = corps.get(champ);
        if (noeud == null || !noeud.isBoolean()) {
            throw new RegleMetierException("CHAMP_INVALIDE", "Le champ « " + champ + " » doit être vrai ou faux.");
        }
        return noeud.asBoolean();
    }
}
