package sn.boutique.installation.service;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.installation.depot.PrestationDepot;
import sn.boutique.installation.dto.PrestationAdmin.Ligne;
import sn.boutique.installation.dto.PrestationAdmin.Requete;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Catalogue des prestations d'installation. Le prix, le libellé et la quantité sont copiés sur chaque ligne de
 * commande : changer un tarif ne touche jamais une commande passée. Une prestation déjà vendue ne se supprime pas, elle
 * se désactive ; une prestation dont dépend une installation obligatoire ne se désactive pas.
 */
@Service
@RequiredArgsConstructor
public class PrestationAdminService {

    private final PrestationDepot depot;
    private final JdbcClient jdbc;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final SlugsInstallation slugs;

    @Transactional(readOnly = true)
    public List<Ligne> lister() {
        return depot.findAll().stream()
                .sorted(Comparator.comparing(Prestation::isActif).reversed().thenComparing(Prestation::getNom))
                .map(p -> Ligne.depuis(p, produits(p.getId()), commandes(p.getId())))
                .toList();
    }

    @Transactional
    public Ligne creer(Requete r) {
        verifierCodeLibre(r.code(), null);
        Prestation p = new Prestation(r.code().strip(), r.nom().strip(), r.prix());
        appliquer(p, r);
        p = depot.saveAndFlush(p);
        journal.enregistrer("PRESTATION_CREEE", "Prestation", p.getId(), null, valeurs(p));
        evenements.publishEvent(new DonneesPubliquesModifiees("prestation " + p.getId()));
        return Ligne.depuis(p, 0, 0);
    }

    @Transactional
    public Ligne modifier(long id, Requete r) {
        Prestation p = trouver(id);
        if (r.version() == null || r.version() != p.getVersion()) {
            throw new ConflitException("MODIFICATION_CONCURRENTE",
                    "Cette prestation a été modifiée entre-temps. Rechargez la liste puis recommencez : rien n'a été écrasé.");
        }
        verifierCodeLibre(r.code(), id);
        if (!r.actif() && p.isActif()) {
            // Produits à installation obligatoire qui en dépendent : par le produit ou par une de leurs variantes
            long obligatoires = jdbc.sql("""
                            select count(distinct p.id) from produit p
                             where p.installation_obligatoire
                               and (p.prestation_id = :id
                                    or exists (select 1 from variante_produit v where v.produit_id = p.id and v.prestation_id = :id))
                            """).param("id", id).query(Long.class).single();
            if (obligatoires > 0) {
                throw new ConflitException("PRESTATION_OBLIGATOIRE",
                        "%d produit(s) exigent cette installation : retirez d'abord l'obligation sur ces produits avant de la désactiver."
                                .formatted(obligatoires));
            }
        }
        Map<String, Object> avant = valeurs(p);
        p.setCode(r.code().strip());
        if (!p.getNom().equals(r.nom().strip())) {
            // Nouvelle adresse de la page d'installation ; l'ancienne redirige (301)
            p.setSlug(slugs.renommer(TypeEntiteSlug.PRESTATION, id, p.getSlug(), r.nom().strip()));
        }
        p.setNom(r.nom().strip());
        p.setPrix(r.prix());
        appliquer(p, r);
        p = depot.saveAndFlush(p);
        journal.enregistrer(actionModification("PRESTATION", (boolean) avant.get("actif"), p.isActif(), "MODIFIEE"),
                "Prestation", id, avant, valeurs(p));
        evenements.publishEvent(new DonneesPubliquesModifiees("prestation " + id));
        return Ligne.depuis(p, produits(id), commandes(id));
    }

    @Transactional
    public void supprimer(long id) {
        Prestation p = trouver(id);
        long commandes = commandes(id);
        long produits = produits(id);
        if (commandes > 0) {
            throw new ConflitException("PRESTATION_UTILISEE",
                    "Cette prestation a déjà été vendue (%d ligne(s) de commande) : elle ne peut plus être supprimée. Désactivez-la : elle ne sera plus proposée, et les commandes et factures existantes gardent leur libellé et leur prix."
                            .formatted(commandes));
        }
        if (produits > 0) {
            throw new ConflitException("PRESTATION_UTILISEE",
                    "%d produit(s) ou variante(s) proposent encore cette prestation : retirez-la de ces produits et variantes, ou désactivez-la."
                            .formatted(produits));
        }
        long packs = jdbc.sql("select count(distinct pack_id) from element_pack where prestation_id = :id").param("id", id)
                .query(Long.class).single();
        if (packs > 0) {
            throw new ConflitException("PRESTATION_UTILISEE",
                    "%d pack(s) comprennent cette prestation : retirez-la de ces packs, ou désactivez-la.".formatted(packs));
        }
        Map<String, Object> avant = valeurs(p);
        depot.delete(p);
        depot.flush();
        journal.enregistrer("PRESTATION_SUPPRIMEE", "Prestation", id, avant, null);
        evenements.publishEvent(new DonneesPubliquesModifiees("prestation " + id));
    }

    private static void appliquer(Prestation p, Requete r) {
        p.setDescription(r.description() == null || r.description().isBlank() ? null : r.description().strip());
        p.setInclus(r.inclus() == null ? "" : r.inclus().strip());
        p.setDureeCreneaux(r.dureeCreneaux());
        p.setGarantieMois(r.garantieMois());
        p.setActif(r.actif());
        p.getCategorieIds().clear();
        if (r.categorieIds() != null) {
            p.getCategorieIds().addAll(new HashSet<>(r.categorieIds()));
        }
        if (r.puissanceCvMin() != null && r.puissanceCvMax() != null && r.puissanceCvMin().compareTo(r.puissanceCvMax()) > 0) {
            throw new RegleMetierException("PUISSANCE_INVALIDE", "La puissance minimale dépasse la puissance maximale.");
        }
        p.setPuissanceCvMin(r.puissanceCvMin());
        p.setPuissanceCvMax(r.puissanceCvMax());
    }

    private Prestation trouver(long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Prestation", id));
    }

    private void verifierCodeLibre(String code, Long idCourant) {
        depot.findByCode(code.strip()).filter(p -> !p.getId().equals(idCourant)).ifPresent(p -> {
            throw new ConflitException("PRESTATION_EXISTANTE", "Le code « " + p.getCode() + " » est déjà utilisé.");
        });
    }

    /** Produits et variantes qui proposent la prestation. */
    private long produits(long id) {
        return jdbc.sql("select (select count(*) from produit where prestation_id = :id) "
                + "+ (select count(*) from variante_produit where prestation_id = :id)").param("id", id).query(Long.class).single();
    }

    private long commandes(long id) {
        // type-ligne: tous — les lignes de prestation sont par nature des lignes de service
        return jdbc.sql("select count(*) from ligne_commande where prestation_id = :id").param("id", id)
                .query(Long.class).single();
    }

    /** Une désactivation ou une réactivation a sa propre action dans le journal, pour la retrouver d'un coup d'œil. */
    static String actionModification(String entite, boolean avant, boolean apres, String ordinaire) {
        if (avant && !apres) {
            return entite + "_DESACTIVEE";
        }
        return !avant && apres ? entite + "_REACTIVEE" : entite + "_" + ordinaire;
    }

    private static Map<String, Object> valeurs(Prestation p) {
        Map<String, Object> valeurs = new LinkedHashMap<>();
        valeurs.put("code", p.getCode());
        valeurs.put("intitule", p.getNom());
        valeurs.put("prix", p.getPrix());
        valeurs.put("inclus", p.getInclus());
        valeurs.put("dureeCreneaux", p.getDureeCreneaux());
        valeurs.put("garantieMois", p.getGarantieMois());
        valeurs.put("actif", p.isActif());
        valeurs.put("categories", p.getCategorieIds().stream().sorted().toList().toString());
        valeurs.put("puissanceCv", (p.getPuissanceCvMin() == null ? "" : p.getPuissanceCvMin().toPlainString()) + " à "
                + (p.getPuissanceCvMax() == null ? "" : p.getPuissanceCvMax().toPlainString()));
        return valeurs;
    }
}
