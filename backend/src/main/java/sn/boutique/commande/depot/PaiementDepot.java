package sn.boutique.commande.depot;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import sn.boutique.commande.modele.Paiement;
import sn.boutique.commande.modele.StatutPaiement;
import sn.boutique.commande.modele.TypeFournisseurPaiement;

public interface PaiementDepot extends JpaRepository<Paiement, Long> {

    List<Paiement> findByCommandeIdOrderByDateCreationDesc(Long commandeId);

    /** Numéro de la commande dont une facture porte ce jeton de retour (empreinte SHA-256). */
    @Query("select p.commande.numero from Paiement p where p.empreinteJetonRetour = :empreinte")
    Optional<String> numeroParEmpreinteRetour(String empreinte);

    Optional<Paiement> findByFournisseurAndReferenceExterne(TypeFournisseurPaiement fournisseur, String referenceExterne);

    /** Numéro de la commande d'un paiement, sans charger le paiement (qui doit être lu après le verrou). */
    @Query("select p.commande.numero from Paiement p where p.id = :id")
    Optional<String> numeroCommande(Long id);

    /** Paiements en ligne d'une commande qui ont une facture chez le prestataire et ne sont pas encore réglés. */
    @Query("select p.id from Paiement p where p.commande.numero = :numero and p.referenceExterne is not null "
            + "and p.statut in :statuts order by p.dateCreation")
    List<Long> idsAVerifier(String numero, java.util.Collection<StatutPaiement> statuts);

    Page<Paiement> findByStatutOrderByDateCreationAsc(StatutPaiement statut, Pageable pageable);

    /** « À rembourser » devient « remboursé » (1 si c'était le cas : deux clics simultanés ne comptent qu'une fois). */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query(
            "update Paiement p set p.statut = sn.boutique.commande.modele.StatutPaiement.REMBOURSE "
                    + "where p.id = :id and p.statut = sn.boutique.commande.modele.StatutPaiement.A_REMBOURSER")
    int marquerRembourse(Long id);
}
