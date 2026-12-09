package sn.boutique.demo;

import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.apresvente.depot.DemandeSavDepot;
import sn.boutique.apresvente.modele.DemandeSav;
import sn.boutique.apresvente.modele.MotifSav;
import sn.boutique.apresvente.modele.StatutSav;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.compte.depot.UtilisateurDepot;
import sn.boutique.compte.modele.Utilisateur;

/**
 * Avis en attente de modération et demandes d'après-vente d'exemple, pour que les écrans « Avis » et « Après-vente » et le
 * tableau de bord montrent des cartes remplies (captures, démonstration). Rattachés au client de démonstration et à sa
 * commande livrée. Idempotent : rien n'est créé si le client a déjà un avis ou une demande. Profil « demo » seulement.
 */
@Slf4j
@Service
@Profile("demo")
@RequiredArgsConstructor
public class RelationClientDemo {

    private final ProprietesDemo proprietes;
    private final UtilisateurDepot utilisateurDepot;
    private final CommandeDepot commandeDepot;
    private final DemandeSavDepot savDepot;
    private final JdbcClient jdbc;

    @Transactional
    public void creer() {
        if (proprietes.clientEmail() == null) {
            return;
        }
        Utilisateur client = utilisateurDepot.findByEmail(proprietes.clientEmail().toLowerCase()).orElse(null);
        if (client == null) {
            return;
        }
        Commande livree = commandeDepot.findByUtilisateurIdOrderByDateCreationDesc(client.getId(),
                        org.springframework.data.domain.PageRequest.of(0, 20)).stream()
                .filter(c -> c.getStatut() == StatutCommande.LIVREE).findFirst().orElse(null);
        boolean dejaFait = jdbc.sql("select (select count(*) from avis where utilisateur_id = :u) "
                + "+ (select count(*) from demande_sav s join commande c on c.id = s.commande_id where c.utilisateur_id = :u)")
                .param("u", client.getId()).query(Long.class).single() > 0;
        if (livree == null || dejaFait) {
            return;
        }
        List<Long> produits = jdbc.sql("select id from produit where actif and date_retrait is null order by id limit 3")
                .query(Long.class).list();
        String[][] avis = {
                {"5", "Livré et posé vite", "Reçu en 24 h à Dakar, bien emballé. La pièce se refroidit vite."},
                {"4", "Bon rapport qualité-prix", "Fait le travail. L'unité extérieure est un peu bruyante mais le prix est correct."},
                {"2", "Déçu par la télécommande", "La télécommande répond mal, il faut s'approcher de l'appareil."},
        };
        for (int i = 0; i < Math.min(avis.length, produits.size()); i++) {
            jdbc.sql("insert into avis (produit_id, utilisateur_id, nom_auteur, note, titre, commentaire, achat_verifie, statut) "
                            + "values (:p, :u, 'Awa Démo', :n, :t, :c, :v, 'EN_ATTENTE')")
                    .param("p", produits.get(i)).param("u", client.getId()).param("n", Integer.parseInt(avis[i][0]))
                    .param("t", avis[i][1]).param("c", avis[i][2]).param("v", i < 2).update();
        }
        List<String> photos = jdbc.sql("select url from media_produit where type = 'IMAGE' order by id limit 2")
                .query(String.class).list();

        DemandeSav parClient = new DemandeSav(livree, MotifSav.DEFECTUEUX,
                "Le climatiseur coule à l'intérieur depuis hier. Les filtres sont propres, le problème continue.");
        parClient.setPhotos(photos);
        parClient.ajouterMessage(client, "Awa Démo", false, false, "Voici des photos du problème.");
        savDepot.save(parClient);

        DemandeSav parEquipe = new DemandeSav(livree, MotifSav.GARANTIE, "Le client demande si la garantie couvre un remplacement de télécommande.");
        parEquipe.setCreeeParEquipe(true);
        parEquipe.setStatut(StatutSav.EN_COURS);
        parEquipe.ajouterMessage(null, "Équipe", true, true, "Demande saisie par l'équipe au nom du client (appel).");
        parEquipe.ajouterMessage(null, "Équipe", true, false, "La garantie couvre la télécommande d'origine ; passez à la boutique avec la facture.");
        savDepot.save(parEquipe);
        log.info("Avis et demandes SAV de démonstration créés pour {}", client.getEmail());
    }
}
