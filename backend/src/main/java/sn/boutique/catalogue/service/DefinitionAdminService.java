package sn.boutique.catalogue.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.depot.DefinitionCaracteristiqueDepot;
import sn.boutique.catalogue.dto.DefinitionAdmin.Ligne;
import sn.boutique.catalogue.dto.DefinitionAdmin.OrdreRequete;
import sn.boutique.catalogue.dto.DefinitionAdmin.Requete;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.TypeCaracteristique;
import sn.boutique.noyau.erreur.ConfirmationRenommage;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Définitions de caractéristiques techniques par catégorie (6d) : libellé, groupe, filtrable, clé de recherche, ordre dans le
 * tableau, position et libellé court sur la carte produit.
 * <ul>
 *   <li>La clé ({@code car_<cle>} dans l'import CSV) est stable et unique dans la branche de l'arbre (catégorie, parentes et
 *       sous-catégories : une définition héritée ne doit pas être ambiguë).</li>
 *   <li>Le type ne change plus dès qu'une valeur existe ; une option de liste utilisée ne se retire pas.</li>
 *   <li>Supprimer une définition utilisée efface ses valeurs : la suppression exige la confirmation du nombre de valeurs vu
 *       par la personne (un chiffre périmé est refusé).</li>
 * </ul>
 * Toute écriture vide les caches publics (filtres, fiches, comparateur) ; la recherche se met à jour par les déclencheurs SQL.
 */
@Service
@RequiredArgsConstructor
public class DefinitionAdminService {

    /** Résultat d'une modification : la ligne relue et les champs changés (journal avant/après). */
    public record Resultat(Ligne ligne, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final DefinitionCaracteristiqueDepot depot;
    private final CategorieDepot categorieDepot;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    // ---------------------------------------------------------------------------------------------- lecture

    /** Définitions de la catégorie et de ses parentes (les héritées en premier, marquées {@code herite}). */
    @Transactional(readOnly = true)
    public List<Ligne> lister(Long categorieId) {
        trouverCategorie(categorieId);
        return jdbc.sql(SELECT + """
                         where d.categorie_id in (
                               with recursive haut(id, parent_id, niveau) as (
                                   select id, parent_id, 0 from categorie where id = :categorie
                                   union all
                                   select c.id, c.parent_id, h.niveau + 1 from categorie c join haut h on c.id = h.parent_id)
                               select id from haut)
                         order by (d.categorie_id = :categorie), d.categorie_id, d.groupe, d.ordre, d.id
                        """)
                .param("categorie", categorieId)
                .query((rs, i) -> ligne(rs, categorieId)).list();
    }

    @Transactional(readOnly = true)
    public Ligne lire(Long id) {
        return jdbc.sql(SELECT + " where d.id = :id").param("id", id).query((rs, i) -> ligne(rs, null)).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Définition de caractéristique", String.valueOf(id)));
    }

    // ---------------------------------------------------------------------------------------------- écriture

    @Transactional
    public Ligne creer(Requete requete) {
        if (requete.categorieId() == null) {
            throw new RegleMetierException("CATEGORIE_REQUISE", "Choisissez la catégorie de la caractéristique.");
        }
        if (requete.cle() == null || requete.cle().isBlank()) {
            throw new RegleMetierException("CLE_REQUISE", "La clé technique est obligatoire (ex. « ram_go »).");
        }
        Categorie categorie = trouverCategorie(requete.categorieId());
        verifierCleLibre(categorie.getId(), requete.cle(), null);
        DefinitionCaracteristique d = new DefinitionCaracteristique(categorie, requete.cle(), requete.libelle().strip(),
                requete.type(), requete.groupe().strip());
        appliquer(d, requete);
        d.setOrdre(requete.ordre() != null ? requete.ordre() : prochainOrdre(categorie.getId()));
        verifierOrdreCarte(categorie.getId(), requete.ordreCarte(), null);
        enregistrer(d);
        publier("création de la caractéristique " + d.getCle());
        return lire(d.getId());
    }

    /** Modification sans confirmation de renommage : refusée si la caractéristique, déjà renseignée, change de libellé ou d'unité. */
    @Transactional
    public Resultat modifier(Long id, Requete requete) {
        return modifier(id, requete, false);
    }

    @Transactional
    public Resultat modifier(Long id, Requete requete, boolean renommageConfirme) {
        DefinitionCaracteristique d = trouver(id);
        if (requete.version() == null || requete.version() != d.getVersion()) {
            throw conflitConcurrent();
        }
        int valeurs = nombreValeurs(id);
        // Le libellé et l'unité s'affichent sur chaque fiche renseignée : « Puissance (CV) » devenu « Capacité (L) » change le sens
        String ancien = libelleAvecUnite(d.getLibelle(), d.getUnite());
        String demande = libelleAvecUnite(requete.libelle().strip(), vide(requete.unite()));
        int produits = valeurs == 0 ? 0 : nombreProduits(id);
        ConfirmationRenommage.verifier(renommageConfirme, ancien, demande, null, null, produits,
                ConfirmationRenommage.nombre(produits, "fiche produit affichera", "fiches produit afficheront")
                        + " « " + demande + " » au lieu de « " + ancien + " »", "");
        if (requete.type() != d.getType() && valeurs > 0) {
            throw new RegleMetierException("TYPE_FIGE", "Cette caractéristique est renseignée sur " + valeurs
                    + " valeur(s) : son type (" + d.getType() + ") ne peut plus changer. Créez une nouvelle caractéristique ou supprimez celle-ci.");
        }
        verifierOptionsUtilisees(id, requete);
        verifierOrdreCarte(d.getCategorie().getId(), requete.ordreCarte(), id);

        Map<String, Object> avant = instantane(d);
        d.setLibelle(requete.libelle().strip());
        d.setType(requete.type());
        d.setGroupe(requete.groupe().strip());
        appliquer(d, requete);
        if (requete.ordre() != null) {
            d.setOrdre(requete.ordre());
        }
        enregistrer(d);
        Map<String, Object> apres = instantane(d);
        Map<String, Object> avantChange = new LinkedHashMap<>();
        Map<String, Object> apresChange = new LinkedHashMap<>();
        apres.forEach((cle, valeur) -> {
            if (!Objects.equals(avant.get(cle), valeur)) {
                avantChange.put(cle, avant.get(cle));
                apresChange.put(cle, valeur);
            }
        });
        publier("caractéristique " + d.getCle());
        return new Resultat(lire(id), avantChange, apresChange);
    }

    /** Nouvel ordre des définitions propres d'une catégorie : la liste doit citer chacune d'elles, une seule fois. */
    @Transactional
    public List<Ligne> ordonner(OrdreRequete requete) {
        List<Long> propres = jdbc.sql("select id from definition_caracteristique where categorie_id = :c")
                .param("c", requete.categorieId()).query(Long.class).list();
        if (requete.ids().size() != propres.size() || !new HashSet<>(requete.ids()).equals(new HashSet<>(propres))) {
            throw new RegleMetierException("ORDRE_INCOMPLET",
                    "La liste doit citer chaque caractéristique de cette catégorie, une seule fois (rechargez la page).");
        }
        OffsetDateTime maintenant = OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
        for (int rang = 0; rang < requete.ids().size(); rang++) {
            jdbc.sql("update definition_caracteristique set ordre = :ordre, version = version + 1, date_modification = :maintenant where id = :id")
                    .param("ordre", rang + 1).param("maintenant", maintenant).param("id", requete.ids().get(rang)).update();
        }
        publier("ordre des caractéristiques");
        return lister(requete.categorieId());
    }

    /**
     * Supprime la définition. Si des valeurs existent, {@code valeursConfirmees} doit être exactement leur nombre actuel
     * (celui montré dans l'avertissement) : un chiffre périmé est refusé. Renvoie un résumé pour le journal.
     */
    @Transactional
    public Map<String, Object> supprimer(Long id, Integer valeursConfirmees) {
        DefinitionCaracteristique d = trouver(id);
        int valeurs = nombreValeurs(id);
        if (valeurs > 0 && !Integer.valueOf(valeurs).equals(valeursConfirmees)) {
            throw new ConflitException("CONFIRMATION_REQUISE", "Cette caractéristique est renseignée sur " + valeurs
                    + " valeur(s) (" + nombreProduits(id) + " produit(s)) : les supprimer est irréversible. Confirmez en indiquant ce nombre.");
        }
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("cle", d.getCle());
        resume.put("libelle", d.getLibelle());
        resume.put("categorieId", d.getCategorie().getId());
        resume.put("valeursSupprimees", valeurs);
        depot.delete(d);
        depot.flush();
        publier("suppression de la caractéristique " + resume.get("cle"));
        return resume;
    }

    // ---------------------------------------------------------------------------------------------- règles

    private void verifierCleLibre(Long categorieId, String cle, Long idCourant) {
        int existantes = jdbc.sql("""
                        with recursive haut(id) as (
                            select id from categorie where id = :c
                            union all select c.parent_id from categorie c join haut h on c.id = h.id where c.parent_id is not null),
                        bas(id) as (
                            select id from categorie where id = :c
                            union all select c.id from categorie c join bas b on c.parent_id = b.id)
                        select count(*) from definition_caracteristique d
                         where d.cle = :cle and d.id <> coalesce(:courant, -1)
                           and d.categorie_id in (select id from haut union select id from bas)
                        """)
                .param("c", categorieId).param("cle", cle).param("courant", idCourant).query(Integer.class).single();
        if (existantes > 0) {
            throw new ConflitException("CLE_DEJA_UTILISEE", "La clé « " + cle
                    + " » existe déjà dans cette catégorie, l'une de ses parentes ou l'une de ses sous-catégories : une clé doit rester sans ambiguïté.");
        }
    }

    private void verifierOrdreCarte(Long categorieId, Short ordreCarte, Long idCourant) {
        if (ordreCarte == null) {
            return;
        }
        jdbc.sql("select libelle from definition_caracteristique where categorie_id = :c and ordre_carte = :o and id <> coalesce(:courant, -1)")
                .param("c", categorieId).param("o", ordreCarte).param("courant", idCourant).query(String.class).optional()
                .ifPresent(libelle -> {
                    throw new ConflitException("ORDRE_CARTE_PRIS", "La position " + ordreCarte
                            + " de la carte produit est déjà prise par « " + libelle + " » : retirez-la d'abord à cette caractéristique.");
                });
    }

    /** Une option de liste utilisée par des produits ne peut pas disparaître. */
    private void verifierOptionsUtilisees(Long id, Requete requete) {
        if (requete.type() != TypeCaracteristique.LISTE || requete.options() == null || requete.options().isEmpty()) {
            return;
        }
        Set<String> permises = new HashSet<>(requete.options().stream().map(String::strip).toList());
        List<String> utilisees = jdbc.sql("select distinct valeur_texte from valeur_caracteristique where definition_id = :id and valeur_texte is not null")
                .param("id", id).query(String.class).list();
        List<String> retirees = utilisees.stream().filter(v -> !permises.contains(v)).sorted().toList();
        if (!retirees.isEmpty()) {
            throw new RegleMetierException("OPTION_UTILISEE", "Ces valeurs sont utilisées par des produits et doivent rester dans la liste : "
                    + String.join(", ", retirees) + ".");
        }
    }

    private static void appliquer(DefinitionCaracteristique d, Requete requete) {
        d.setUnite(vide(requete.unite()));
        d.setFiltrable(requete.filtrable());
        d.setCleRecherche(requete.cleRecherche());
        d.setOrdreCarte(requete.ordreCarte());
        d.setLibelleCourt(vide(requete.libelleCourt()));
        // Les options n'existent que pour une liste (contrainte en base) ; doublons et espaces superflus écartés
        if (requete.type() == TypeCaracteristique.LISTE && requete.options() != null && !requete.options().isEmpty()) {
            d.setOptions(new ArrayList<>(new LinkedHashSet<>(requete.options().stream().map(String::strip).toList())));
        } else {
            d.setOptions(null);
        }
    }

    private static Map<String, Object> instantane(DefinitionCaracteristique d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("libelle", d.getLibelle());
        m.put("unite", d.getUnite());
        m.put("type", d.getType().name());
        m.put("groupe", d.getGroupe());
        m.put("filtrable", d.isFiltrable());
        m.put("cleRecherche", d.isCleRecherche());
        m.put("ordre", d.getOrdre());
        m.put("ordreCarte", d.getOrdreCarte());
        m.put("libelleCourt", d.getLibelleCourt());
        m.put("options", d.getOptions());
        return m;
    }

    // ---------------------------------------------------------------------------------------------- aides

    private static final String SELECT = """
            select d.id, d.version, d.categorie_id, c.nom as categorie, d.cle, d.libelle, d.unite, d.type, d.groupe,
                   d.filtrable, d.cle_recherche, d.ordre, d.ordre_carte, d.libelle_court,
                   (select array_agg(x order by o) from jsonb_array_elements_text(d.options) with ordinality as t(x, o)) as options,
                   (select count(*) from valeur_caracteristique v where v.definition_id = d.id) as valeurs,
                   (select count(distinct v.produit_id) from valeur_caracteristique v where v.definition_id = d.id) as produits
              from definition_caracteristique d join categorie c on c.id = d.categorie_id
            """;

    private Ligne ligne(java.sql.ResultSet rs, Long categorieAffichee) throws java.sql.SQLException {
        long categorieId = rs.getLong("categorie_id");
        return new Ligne(rs.getLong("id"), rs.getLong("version"), categorieId, rs.getString("categorie"),
                categorieAffichee != null && categorieAffichee != categorieId, rs.getString("cle"), rs.getString("libelle"),
                rs.getString("unite"), TypeCaracteristique.valueOf(rs.getString("type")), rs.getString("groupe"),
                rs.getBoolean("filtrable"), rs.getBoolean("cle_recherche"), rs.getInt("ordre"),
                rs.getObject("ordre_carte") == null ? null : Short.valueOf(rs.getShort("ordre_carte")), rs.getString("libelle_court"), lireOptions(rs.getArray("options")),
                rs.getInt("valeurs"), rs.getInt("produits"));
    }

    private static List<String> lireOptions(java.sql.Array tableau) throws java.sql.SQLException {
        return tableau == null ? null : List.of((String[]) tableau.getArray());
    }

    private DefinitionCaracteristique trouver(Long id) {
        return depot.findById(id)
                .orElseThrow(() -> new RessourceIntrouvableException("Définition de caractéristique", String.valueOf(id)));
    }

    private Categorie trouverCategorie(Long id) {
        return categorieDepot.findById(id).orElseThrow(() -> new RegleMetierException("CATEGORIE_INCONNUE",
                "La catégorie n° " + id + " n'existe pas."));
    }

    private int prochainOrdre(Long categorieId) {
        return jdbc.sql("select coalesce(max(ordre), 0) + 1 from definition_caracteristique where categorie_id = :c")
                .param("c", categorieId).query(Integer.class).single();
    }

    private static String libelleAvecUnite(String libelle, String unite) {
        return unite == null ? libelle : libelle + " (" + unite + ")";
    }

    private int nombreValeurs(Long id) {
        return jdbc.sql("select count(*) from valeur_caracteristique where definition_id = :id").param("id", id)
                .query(Integer.class).single();
    }

    private int nombreProduits(Long id) {
        return jdbc.sql("select count(distinct produit_id) from valeur_caracteristique where definition_id = :id")
                .param("id", id).query(Integer.class).single();
    }

    private static String vide(String texte) {
        return texte == null || texte.isBlank() ? null : texte.strip();
    }

    private void enregistrer(DefinitionCaracteristique d) {
        try {
            depot.saveAndFlush(d);
        } catch (OptimisticLockingFailureException e) {
            throw conflitConcurrent();
        }
    }

    private void publier(String origine) {
        evenements.publishEvent(new DonneesPubliquesModifiees(origine));
    }

    private static ConflitException conflitConcurrent() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Cette caractéristique a été modifiée entre-temps par quelqu'un d'autre : rechargez la page avant de réessayer.");
    }
}
