package sn.boutique.commande.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import sn.boutique.commande.modele.ModeLivraison;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.StatutCommande;

/**
 * Page de suivi d'une commande par son lien (sans compte). Rien d'inutile : pas d'e-mail ni d'adresse complète
 * (téléphone et adresse sont partiellement masqués), pas d'adresse IP, pas d'auteur des changements de statut,
 * pas d'attribution marketing.
 *
 * @param nomClient            prénom seulement, pour le « Merci Awa »
 * @param telephoneMasque      « +221 77 ••• •• 67 »
 * @param adresseMasquee       « Rue ••• , Médina, Dakar » ou le lieu de retrait ; null si rien à afficher
 * @param expireLe             fin de la réservation tant que la commande attend un paiement ou un appel
 * @param peutReprendrePaiement paiement en ligne non réglé, commande non expirée
 * @param remboursementEnCours un paiement reçu pour cette commande ne peut pas être honoré (articles épuisés après
 *                             expiration, ou paiement en double) : il sera remboursé
 * @param numeroFacture        facture émise (paiement confirmé ou livraison encaissée), sinon null : téléchargeable par le lien
 * @param numerosAvoirs        avoirs émis sur les factures de la commande
 * @param numerosFacturesComplementaires suppléments constatés à l'installation
 * @param packs                packs commandés : un seul article chacun dans les événements de suivi (SKU du pack), à
 *                             la place de leurs composants
 * @param dateLivraisonPrevue date de livraison prévue (fixée par l'équipe, sinon estimée depuis la confirmation) ;
 *                            null tant que la commande n'est pas confirmée, en retrait ou terminée
 * @param livraisonFixee      la date a été fixée par l'équipe (sinon estimée)
 * @param achatASuivre         un événement de conversion est dû et n'a pas encore été émis par le navigateur : pour
 *                             un paiement en ligne, la commande est payée (événement « achat ») ; pour un paiement à
 *                             la livraison, la commande est passée et non annulée (événement « commande_livraison »,
 *                             PAS un achat : le vrai achat part du serveur à la livraison)
 * @param conversionAmelioree  empreintes SHA-256 du client pour les conversions améliorées de Google Ads ; null sans
 *                             consentement publicitaire du visiteur (cookie du bandeau) ou sans donnée utilisable
 */
public record SuiviCommandeReponse(
        String numero,
        StatutCommande statut,
        Instant dateCreation,
        Instant expireLe,
        String prenomClient,
        String telephoneMasque,
        ModeLivraison modeLivraison,
        String zoneLivraison,
        String adresseMasquee,
        ModePaiement modePaiement,
        List<Ligne> lignes,
        long sousTotal,
        long fraisLivraison,
        long remise,
        long total,
        String codePromo,
        List<Etape> etapes,
        boolean peutReprendrePaiement,
        boolean achatASuivre,
        boolean remboursementEnCours,
        String numeroFacture,
        List<String> numerosAvoirs,
        List<String> numerosFacturesComplementaires,
        ConversionAmelioree conversionAmelioree,
        List<Pack> packs,
        LocalDate dateLivraisonPrevue,
        boolean livraisonFixee) {

    public record Pack(String sku, String nom, String imageUrl, long prixUnitaire, int quantite, long total) {
    }

    /**
     * {@code marque} et {@code categorie} : pour les événements de suivi (item_brand, item_category), jamais null.
     * {@code type} : seules les lignes {@code PRODUIT} sont des articles des flux (item_id = SKU) ; les prestations
     * comptent dans la valeur de l'achat mais ne sont pas envoyées comme articles.
     */
    public record Ligne(String sku, String nomProduit, String libelleVariante, String imageUrl, long prixUnitaire,
                        int quantite, long totalLigne, String marque, String categorie, String type,
                        // en-tête du pack dont la ligne est un composant, ou null
                        String pack) {
    }

    /** Données hachées (SHA-256 hexadécimal) : aucune donnée en clair. Chaque champ peut être null. */
    public record ConversionAmelioree(String emailHache, String telephoneHache, String prenomHache, String nomHache,
                                      String pays) {
    }

    /** Changement de statut tel que le client le voit (sans commentaire interne ni auteur). */
    public record Etape(StatutCommande statut, Instant date) {
    }
}
