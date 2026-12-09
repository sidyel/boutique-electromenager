package sn.boutique.installation.service;

import java.util.Comparator;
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
import sn.boutique.installation.depot.SupplementDepot;
import sn.boutique.installation.dto.SupplementAdmin.Ligne;
import sn.boutique.installation.dto.SupplementAdmin.Requete;
import sn.boutique.installation.modele.Supplement;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Suppléments à prix fixe (« mètre de liaison supplémentaire »). Le technicien les constate sur place (E2c) : la ligne
 * de commande en copie le libellé et le prix, un changement de tarif ne touche donc aucune intervention passée.
 * Ils se désactivent, ils ne se suppriment que tant qu'aucune ligne ne les utilise (vérifié en E2c).
 */
@Service
@RequiredArgsConstructor
public class SupplementAdminService {

    private final SupplementDepot depot;
    private final JdbcClient jdbc;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;

    @Transactional(readOnly = true)
    public List<Ligne> lister() {
        return depot.findAll().stream()
                .sorted(Comparator.comparing(Supplement::isActif).reversed().thenComparing(Supplement::getNom))
                .map(Ligne::depuis).toList();
    }

    @Transactional
    public Ligne creer(Requete r) {
        verifierCodeLibre(r.code(), null);
        Supplement s = new Supplement(r.code().strip(), r.nom().strip(), r.prix());
        appliquer(s, r);
        s = depot.saveAndFlush(s);
        journal.enregistrer("SUPPLEMENT_CREE", "Supplement", s.getId(), null, valeurs(s));
        evenements.publishEvent(new DonneesPubliquesModifiees("supplément " + s.getId()));
        return Ligne.depuis(s);
    }

    @Transactional
    public Ligne modifier(long id, Requete r) {
        Supplement s = trouver(id);
        if (r.version() == null || r.version() != s.getVersion()) {
            throw new ConflitException("MODIFICATION_CONCURRENTE",
                    "Ce supplément a été modifié entre-temps. Rechargez la liste puis recommencez : rien n'a été écrasé.");
        }
        verifierCodeLibre(r.code(), id);
        Map<String, Object> avant = valeurs(s);
        s.setCode(r.code().strip());
        s.setNom(r.nom().strip());
        s.setPrix(r.prix());
        appliquer(s, r);
        s = depot.saveAndFlush(s);
        journal.enregistrer(PrestationAdminService.actionModification("SUPPLEMENT", (boolean) avant.get("actif"), s.isActif(),
                "MODIFIE"), "Supplement", id, avant, valeurs(s));
        evenements.publishEvent(new DonneesPubliquesModifiees("supplément " + id));
        return Ligne.depuis(s);
    }

    @Transactional
    public void supprimer(long id) {
        Supplement s = trouver(id);
        // type-ligne: tous — un supplément vendu est une ligne de commande de type SUPPLEMENT
        long ventes = jdbc.sql("select count(*) from ligne_commande where supplement_id = :id").param("id", id)
                .query(Long.class).single();
        if (ventes > 0) {
            throw new ConflitException("SUPPLEMENT_UTILISE",
                    "Ce supplément a déjà été facturé (%d ligne(s) de commande) : il ne peut plus être supprimé. Désactivez-le : il ne sera plus proposé, et les commandes et factures existantes gardent leur libellé et leur prix."
                            .formatted(ventes));
        }
        Map<String, Object> avant = valeurs(s);
        depot.delete(s);
        depot.flush();
        journal.enregistrer("SUPPLEMENT_SUPPRIME", "Supplement", id, avant, null);
        evenements.publishEvent(new DonneesPubliquesModifiees("supplément " + id));
    }

    private static void appliquer(Supplement s, Requete r) {
        s.setDescription(r.description() == null || r.description().isBlank() ? null : r.description().strip());
        s.setUnite(r.unite().strip());
        s.setActif(r.actif());
    }

    private Supplement trouver(long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Supplément", id));
    }

    private void verifierCodeLibre(String code, Long idCourant) {
        depot.findByCode(code.strip()).filter(s -> !s.getId().equals(idCourant)).ifPresent(s -> {
            throw new ConflitException("SUPPLEMENT_EXISTANT", "Le code « " + s.getCode() + " » est déjà utilisé.");
        });
    }

    private static Map<String, Object> valeurs(Supplement s) {
        Map<String, Object> valeurs = new LinkedHashMap<>();
        valeurs.put("code", s.getCode());
        valeurs.put("intitule", s.getNom());
        valeurs.put("unite", s.getUnite());
        valeurs.put("prix", s.getPrix());
        valeurs.put("actif", s.isActif());
        return valeurs;
    }
}
