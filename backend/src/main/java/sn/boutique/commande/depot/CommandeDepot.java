package sn.boutique.commande.depot;

import java.util.Optional;
import java.util.List;
import java.time.Instant;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.StatutCommande;

public interface CommandeDepot extends JpaRepository<Commande, Long> {

    Optional<Commande> findByNumero(String numero);

    Page<Commande> findByUtilisateurIdOrderByDateCreationDesc(Long utilisateurId, Pageable pageable);

    /** Utilisations d'un code promo par un client connecté (commandes non annulées). */
    long countByUtilisateurIdAndCodePromoAndStatutNot(Long utilisateurId, String codePromo, StatutCommande statut);

    /** Page de suivi : le jeton du lien est cherché par son empreinte SHA-256. */
    Optional<Commande> findByEmpreinteJetonSuivi(String empreinte);

    /** Même chose, avec verrou : annulation, confirmation et expiration ne s'exécutent jamais en double. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Commande c where c.id = :id")
    Optional<Commande> findByIdPourMiseAJour(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Commande c where c.numero = :numero")
    Optional<Commande> findByNumeroPourMiseAJour(String numero);

    /** Commandes à la livraison encore à confirmer pour ce numéro (plafond configurable). */
    long countByTelephoneClientAndStatutAndModePaiement(String telephoneClient, StatutCommande statut, ModePaiement modePaiement);

    /** Commandes sur commande encore sans acompte pour ce numéro (limite des commandes en attente). */
    @org.springframework.data.jpa.repository.Query("""
            select count(c) from Commande c where c.telephoneClient = :telephone
               and c.surCommandeEtape in (sn.boutique.commande.modele.EtapeSurCommande.A_VERIFIER,
                                          sn.boutique.commande.modele.EtapeSurCommande.ACOMPTE_DEMANDE)
               and c.statut not in (sn.boutique.commande.modele.StatutCommande.ANNULEE,
                                    sn.boutique.commande.modele.StatutCommande.REMBOURSEE)
            """)
    long compterSurCommandeSansAcompte(@org.springframework.data.repository.query.Param("telephone") String telephone);

    /** Utilisations d'un code promo par un invité, identifié par son numéro de téléphone. */
    long countByTelephoneClientAndCodePromoAndStatutNot(String telephoneClient, String codePromo,
                                                        StatutCommande statut);

    Page<Commande> findByStatutOrderByDateCreationAsc(StatutCommande statut, Pageable pageable);

    /** Autres commandes du même numéro de téléphone (repérer les fausses commandes), les plus récentes d'abord. */
    @Query("select c from Commande c where c.telephoneClient = :telephone and c.numero <> :numero "
            + "order by c.dateCreation desc")
    List<Commande> autresCommandesDuTelephone(String telephone, String numero, Pageable pageable);

    /** Répartition (statut, motif d'annulation) des autres commandes de ce numéro. */
    @Query("select c.statut, c.motifAnnulation, count(c) from Commande c where c.telephoneClient = :telephone "
            + "and c.numero <> :numero group by c.statut, c.motifAnnulation")
    List<Object[]> repartitionDuTelephone(String telephone, String numero);

    /** Prochaine commande à confirmer après celle-ci (la plus ancienne d'abord). */
    List<Commande> findByStatutAndNumeroNotOrderByDateCreationAsc(StatutCommande statut, String numero, Pageable pageable);

    /** Signature de la file d'un statut : change dès qu'une commande y entre, en sort ou y est modifiée. */
    @Query("select count(c), max(c.dateModification) from Commande c where c.statut = :statut")
    List<Object[]> signatureDuStatut(StatutCommande statut);

    /** Annulations par motif (statistiques du service client). */
    @Query("select c.motifAnnulation, count(c) from Commande c where c.statut = 'ANNULEE' and c.motifAnnulation is not null "
            + "and c.dateCreation >= :depuis group by c.motifAnnulation")
    List<Object[]> annulationsParMotif(Instant depuis);

    /** Prochaine valeur du compteur des numéros de commande (voir NumeroCommande). */
    @Query(value = "select nextval('sequence_numero_commande')", nativeQuery = true)
    long prochaineValeurNumero();
}
