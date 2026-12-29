package sn.boutique.commande.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.authentification.securite.GenerateurJetons;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.dto.SuiviCommandeReponse;
import sn.boutique.commande.facture.DocumentsCommandeService;
import sn.boutique.commande.dto.SuiviCommandeReponse.ConversionAmelioree;
import sn.boutique.commande.dto.SuiviCommandeReponse.Etape;
import sn.boutique.commande.dto.SuiviCommandeReponse.Ligne;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.ModeLivraison;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.modele.StatutPaiement;
import sn.boutique.commande.paiement.PaiementService;
import sn.boutique.marketing.service.HachageConversion;
import sn.boutique.noyau.consentement.ConsentementService;
import sn.boutique.noyau.consentement.ConsentementService.Finalite;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Page de suivi d'une commande par son lien (sans compte).
 * <p>
 * Le jeton fait 256 bits et seule son empreinte SHA-256 est en base : introuvable = 404, sans distinguer « jamais existé » de « format invalide ». La réponse
 * ne contient que ce dont le client a besoin, avec le téléphone et l'adresse partiellement masqués : quelqu'un qui
 * verrait le lien par-dessus l'épaule ou dans un message transféré n'apprend ni le numéro complet ni la rue.
 */
@Service
@RequiredArgsConstructor
public class SuiviCommandeService {

    private static final Pattern FORMAT_JETON = Pattern.compile("[A-Za-z0-9_-]{43}");
    /** Statuts depuis lesquels la vente est acquise : l'événement « achat » des régies peut partir. */
    private static final Set<StatutCommande> VENTE_ACQUISE = EnumSet.of(StatutCommande.PAYEE,
            StatutCommande.CONFIRMEE, StatutCommande.EN_PREPARATION, StatutCommande.EXPEDIEE, StatutCommande.LIVREE);

    private final CommandeDepot commandeDepot;
    private final PaiementService paiementService;
    private final JdbcClient jdbc;
    private final Clock horloge;
    private final DocumentsCommandeService documents;
    private final ConsentementService consentement;
    private final sn.boutique.installation.service.LivraisonPrevueService livraisonPrevue;

    @Transactional(readOnly = true)
    public SuiviCommandeReponse lire(String jeton) {
        return construire(trouver(jeton));
    }

    /** Même présentation pour le client connecté (détail de commande de l'espace client) : l'appelant a vérifié le droit. */
    @Transactional(readOnly = true)
    public SuiviCommandeReponse construire(Commande commande) {
        boolean peutReprendre = commande.getStatut() == StatutCommande.EN_ATTENTE_PAIEMENT
                && commande.getModePaiement().enLigne()
                && commande.getExpireLe() != null && commande.getExpireLe().isAfter(horloge.instant())
                && paiementService.enLigneDisponible();
        // type-ligne: tous
        List<Ligne> lignes = commande.getLignes().stream()
                .map(l -> new Ligne(l.getSku(), l.getNomProduit(), l.getLibelleVariante(), l.getImageUrl(),
                        l.getPrixUnitaire(), l.getQuantite(), l.getTotalLigne(), marque(l), categorie(l), l.getType().name(),
                        l.getPackCommande() == null ? null : l.getPackCommande().intitule()))
                .toList();
        var pieces = documents.piecesDe(commande);
        var livraison = commande.getModeLivraison() == ModeLivraison.RETRAIT_MAGASIN
                ? java.util.Optional.<sn.boutique.installation.service.LivraisonPrevueService.Livraison>empty()
                : livraisonPrevue.lire(commande.getId());
        List<Etape> etapes = commande.getHistorique().stream()
                .map(h -> new Etape(h.getNouveauStatut(), h.getDateCreation()))
                .toList();
        return new SuiviCommandeReponse(commande.getNumero(), commande.getStatut(), commande.getDateCreation(),
                commande.getExpireLe(), prenom(commande.getNomClient()), telephoneMasque(commande.getTelephoneClient()),
                commande.getModeLivraison(),
                commande.getZoneLivraison() == null ? null : commande.getZoneLivraison().getNom(),
                adresseMasquee(commande), commande.getModePaiement(), lignes, commande.getSousTotal(),
                commande.getFraisLivraison(), commande.getRemise(), commande.getTotal(), commande.getCodePromo(), etapes,
                peutReprendre, evenementDu(commande),
                commande.getPaiements().stream().anyMatch(p -> p.getStatut() == StatutPaiement.A_REMBOURSER),
                pieces.numeroFacture(), pieces.numerosAvoirs(), pieces.numerosComplementaires(),
                conversionAmelioree(commande),
                commande.getPacks().stream().map(k -> new SuiviCommandeReponse.Pack(k.getSku(), k.getNom(),
                        k.getImageUrl(), k.getPrixUnitaire(), k.getQuantite(), k.getTotal())).toList(),
                livraison.map(sn.boutique.installation.service.LivraisonPrevueService.Livraison::date).orElse(null),
                livraison.map(sn.boutique.installation.service.LivraisonPrevueService.Livraison::fixee).orElse(false));
    }

    /**
     * Un événement de conversion est dû au navigateur : pas encore émis, et
     * <ul>
     *   <li>paiement en ligne : la vente est acquise (payée) ;</li>
     *   <li>paiement à la livraison : la commande est passée et ni annulée ni remboursée. Ce n'est pas encore une
     *       vente (elle peut être refusée à la porte) : le navigateur envoie « commande_livraison », et le vrai
     *       achat part du serveur à la livraison (ADR 0008 §10).</li>
     * </ul>
     */
    private static boolean evenementDu(Commande commande) {
        // Sur devis : Meta par le serveur, Google par le fichier d'import ; le navigateur la compterait deux fois
        if (commande.getAchatSuiviLe() != null || commande.getModePaiement().parVersements()) {
            return false;
        }
        return commande.getModePaiement() == ModePaiement.A_LA_LIVRAISON
                ? commande.getStatut() != StatutCommande.ANNULEE && commande.getStatut() != StatutCommande.REMBOURSEE
                : VENTE_ACQUISE.contains(commande.getStatut());
    }

    private static String marque(LigneCommande ligne) {
        return ligne.getVariante() == null ? "" : ligne.getVariante().getProduit().getMarque().getNom();
    }

    private static String categorie(LigneCommande ligne) {
        return ligne.getVariante() == null ? "" : ligne.getVariante().getProduit().getCategorie().getNom();
    }

    /** Empreintes pour les conversions améliorées de Google : seulement avec le consentement publicitaire. */
    private ConversionAmelioree conversionAmelioree(Commande commande) {
        if (!consentement.autorise(Finalite.MESURE_PUBLICITAIRE)) {
            return null;
        }
        String nomComplet = commande.getNomClient() == null ? "" : commande.getNomClient().strip();
        int espace = nomComplet.indexOf(' ');
        String prenom = espace < 0 ? nomComplet : nomComplet.substring(0, espace);
        String nom = espace < 0 ? null : nomComplet.substring(espace + 1);
        String email = HachageConversion.sha256(HachageConversion.emailGoogle(commande.getEmailClient()).orElse(null));
        String telephone = HachageConversion.sha256(HachageConversion.telephoneE164(commande.getTelephoneClient()).orElse(null));
        String prenomHache = HachageConversion.sha256(HachageConversion.nomPropre(prenom).orElse(null));
        String nomHache = HachageConversion.sha256(HachageConversion.nomPropre(nom).orElse(null));
        if (email == null && telephone == null) {
            return null;
        }
        return new ConversionAmelioree(email, telephone, prenomHache, nomHache, "SN");
    }

    /**
     * « Reprendre le paiement » : nouvelle facture chez le prestataire pour la même commande, tant qu'elle n'a
     * pas expiré. Le stock reste celui de la réservation initiale.
     *
     * @return page de paiement du prestataire
     */
    public String reprendrePaiement(String jeton) {
        return paiementService.reprendre(trouver(jeton).getNumero());
    }

    /** Reprise pour une commande dont l'appelant a déjà vérifié le droit (client connecté). */
    public String reprendrePaiementDe(String numero) {
        return paiementService.reprendre(numero);
    }

    /**
     * Revendique l'émission de l'événement « achat » (pixel, dataLayer) : une seule fois par commande, même si la
     * page de suivi est ouverte dans deux onglets. Seul l'appelant qui reçoit {@code true} émet l'événement.
     * Refusé tant que l'événement n'est pas dû : paiement en ligne, commande payée ; paiement à la livraison,
     * commande passée et non annulée.
     */
    @Transactional
    public boolean revendiquerAchat(String jeton) {
        trouver(jeton);
        return jdbc.sql("""
                        update commande set achat_suivi_le = :maintenant
                         where empreinte_jeton_suivi = :empreinte and achat_suivi_le is null
                           and ((mode_paiement = 'A_LA_LIVRAISON' and statut not in ('ANNULEE', 'REMBOURSEE'))
                                or (mode_paiement not in ('A_LA_LIVRAISON', 'SUR_DEVIS', 'ACOMPTE_SOLDE', 'ECHELONNE')
                                    and statut in ('PAYEE', 'CONFIRMEE', 'EN_PREPARATION', 'EXPEDIEE', 'LIVREE')))
                        """)
                .param("maintenant", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC))
                .param("empreinte", GenerateurJetons.empreinte(jeton))
                .update() == 1;
    }

    /** La commande d'un lien de suivi (404 pour tout jeton inconnu ou mal formé). */
    public Commande commandeDuJeton(String jeton) {
        return trouver(jeton);
    }

    private Commande trouver(String jeton) {
        if (jeton == null || !FORMAT_JETON.matcher(jeton).matches()) {
            throw new RessourceIntrouvableException("Commande", "suivi");
        }
        return commandeDepot.findByEmpreinteJetonSuivi(GenerateurJetons.empreinte(jeton))
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", "suivi"));
    }

    /** « Awa Diop » → « Awa » : le prénom suffit pour dire merci. */
    static String prenom(String nomComplet) {
        if (nomComplet == null || nomComplet.isBlank()) {
            return null;
        }
        return nomComplet.strip().split("\\s+")[0];
    }

    /** +221771234567 → « +221 77 ••• •• 67 » */
    static String telephoneMasque(String telephone) {
        if (telephone == null || telephone.length() != 13) {
            return null;
        }
        return "+221 " + telephone.substring(4, 6) + " ••• •• " + telephone.substring(11);
    }

    /** Quartier et ville seulement : la rue et le point de repère restent cachés. */
    static String adresseMasquee(Commande commande) {
        if (commande.getModeLivraison() == ModeLivraison.RETRAIT_MAGASIN) {
            return null;
        }
        var adresse = commande.getAdresseLivraison();
        if (adresse == null) {
            return null;
        }
        return adresse.getQuartier() + ", " + adresse.getVille() + " (adresse complète communiquée au livreur)";
    }
}
