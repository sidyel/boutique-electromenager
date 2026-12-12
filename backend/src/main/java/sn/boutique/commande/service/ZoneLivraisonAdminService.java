package sn.boutique.commande.service;

import java.util.ArrayList;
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
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.installation.service.SlugsInstallation;
import sn.boutique.commande.depot.ZoneLivraisonDepot;
import sn.boutique.commande.dto.ZoneLivraisonAdmin.Ligne;
import sn.boutique.commande.dto.ZoneLivraisonAdmin.Requete;
import sn.boutique.commande.modele.ZoneLivraison;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Zones de livraison et tarifs. Le tarif est copié sur chaque commande à sa création ({@code frais_livraison}) : changer
 * un tarif ne touche jamais une commande passée. Une zone déjà utilisée par des commandes ne se supprime pas (clé
 * étrangère), elle se désactive : elle disparaît du tunnel de commande mais reste lisible sur les commandes passées.
 */
@Service
@RequiredArgsConstructor
public class ZoneLivraisonAdminService {

    private final ZoneLivraisonDepot depot;
    private final JdbcClient jdbc;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final SlugsInstallation slugs;

    @Transactional(readOnly = true)
    public List<Ligne> lister() {
        Map<Long, Long> utilisations = new LinkedHashMap<>();
        jdbc.sql("select zone_livraison_id, count(*) from commande where zone_livraison_id is not null group by zone_livraison_id")
                .query((rs, n) -> utilisations.put(rs.getLong(1), rs.getLong(2))).list();
        return depot.findAll().stream()
                .sorted(Comparator.comparing(ZoneLivraison::isActif).reversed()
                        .thenComparingLong(ZoneLivraison::getTarif).thenComparing(ZoneLivraison::getNom))
                .map(z -> Ligne.depuis(z, utilisations.getOrDefault(z.getId(), 0L)))
                .toList();
    }

    @Transactional
    public Ligne creer(Requete r) {
        verifierNomLibre(r.nom(), null);
        ZoneLivraison zone = new ZoneLivraison(r.nom().strip(), r.tarif(), r.delaiJours());
        zone.setVillesQuartiers(nettoyer(r.villesQuartiers()));
        zone.setActif(r.actif());
        appliquerInstallation(zone, r);
        zone = depot.saveAndFlush(zone);
        journal.enregistrer("ZONE_LIVRAISON_CREEE", "ZoneLivraison", zone.getId(), null, valeurs(zone));
        evenements.publishEvent(new DonneesPubliquesModifiees("zone de livraison " + zone.getId()));
        return Ligne.depuis(zone, 0);
    }

    @Transactional
    public Ligne modifier(long id, Requete r) {
        ZoneLivraison zone = trouver(id);
        if (r.version() == null || r.version() != zone.getVersion()) {
            throw new ConflitException("MODIFICATION_CONCURRENTE",
                    "Cette zone a été modifiée entre-temps. Rechargez la liste puis recommencez : rien n'a été écrasé.");
        }
        verifierNomLibre(r.nom(), id);
        Map<String, Object> avant = valeurs(zone);
        if (!zone.getNom().equals(r.nom().strip())) {
            // Nouvelle adresse de la page d'installation ; l'ancienne redirige (301)
            zone.setSlug(slugs.renommer(TypeEntiteSlug.ZONE, id, zone.getSlug(), r.nom().strip()));
        }
        zone.setNom(r.nom().strip());
        zone.setVillesQuartiers(nettoyer(r.villesQuartiers()));
        zone.setTarif(r.tarif());
        zone.setDelaiJours(r.delaiJours());
        zone.setActif(r.actif());
        appliquerInstallation(zone, r);
        zone = depot.saveAndFlush(zone);
        journal.enregistrer("ZONE_LIVRAISON_MODIFIEE", "ZoneLivraison", id, avant, valeurs(zone));
        evenements.publishEvent(new DonneesPubliquesModifiees("zone de livraison " + id));
        return Ligne.depuis(zone, utilisations(id));
    }

    @Transactional
    public void supprimer(long id) {
        ZoneLivraison zone = trouver(id);
        long commandes = utilisations(id);
        if (commandes > 0) {
            throw new ConflitException("ZONE_UTILISEE", "Cette zone est utilisée par " + commandes
                    + " commande(s) : elle ne peut pas être supprimée. Désactivez-la : elle n'apparaîtra plus aux clients.");
        }
        Map<String, Object> avant = valeurs(zone);
        depot.delete(zone);
        depot.flush();
        journal.enregistrer("ZONE_LIVRAISON_SUPPRIMEE", "ZoneLivraison", id, avant, null);
        evenements.publishEvent(new DonneesPubliquesModifiees("zone de livraison " + id));
    }

    private ZoneLivraison trouver(long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Zone de livraison", id));
    }

    private long utilisations(long id) {
        return jdbc.sql("select count(*) from commande where zone_livraison_id = :id").param("id", id)
                .query(Long.class).single();
    }

    private void verifierNomLibre(String nom, Long idCourant) {
        depot.findAll().stream()
                .filter(z -> z.getNom().equalsIgnoreCase(nom.strip()) && !z.getId().equals(idCourant))
                .findAny().ifPresent(z -> {
                    throw new ConflitException("ZONE_EXISTANTE", "Une zone porte déjà le nom « " + z.getNom() + " ».");
                });
    }

    /** Champs d'installation absents de la requête : inchangés (un formulaire partiel n'efface rien). */
    private static void appliquerInstallation(ZoneLivraison zone, Requete r) {
        if (r.installationDisponible() != null) {
            zone.setInstallationDisponible(r.installationDisponible());
        }
        if (r.delaiInstallationJours() != null) {
            zone.setDelaiInstallationJours(r.delaiInstallationJours());
        }
        if (r.capaciteCreneau() != null) {
            zone.setCapaciteCreneau(r.capaciteCreneau());
        }
        if (r.supplementDeplacement() != null) {
            zone.setSupplementDeplacement(r.supplementDeplacement());
        }
    }

    private static List<String> nettoyer(List<String> villes) {
        return new ArrayList<>(villes.stream().map(String::strip).filter(v -> !v.isEmpty()).distinct().toList());
    }

    private static Map<String, Object> valeurs(ZoneLivraison z) {
        Map<String, Object> valeurs = new LinkedHashMap<>();
        valeurs.put("nom", z.getNom());
        valeurs.put("villesQuartiers", z.getVillesQuartiers());
        valeurs.put("tarif", z.getTarif());
        valeurs.put("delaiJours", z.getDelaiJours());
        valeurs.put("actif", z.isActif());
        valeurs.put("installationDisponible", z.isInstallationDisponible());
        valeurs.put("delaiInstallationJours", z.getDelaiInstallationJours());
        valeurs.put("capaciteCreneau", z.getCapaciteCreneau());
        valeurs.put("supplementDeplacement", z.getSupplementDeplacement());
        return valeurs;
    }
}
