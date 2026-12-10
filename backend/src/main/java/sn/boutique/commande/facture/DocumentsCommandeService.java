package sn.boutique.commande.facture;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.authentification.securite.GenerateurJetons;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Téléchargement des factures et avoirs, par trois chemins : le lien de suivi (client sans compte, y compris sans
 * e-mail), le compte du client connecté (sa propre commande seulement), et le personnel (par numéro de pièce).
 * <p>
 * Une pièce qui n'existe pas, qui n'appartient pas au demandeur ou dont le lien est invalide donne toujours la même
 * erreur 404 : on ne révèle pas l'existence d'une commande ou d'une facture à qui n'y a pas droit.
 */
@Service
@RequiredArgsConstructor
public class DocumentsCommandeService {

    private static final Pattern FORMAT_JETON = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final CommandeDepot commandeDepot;
    private final FactureDepot factureDepot;
    private final AvoirDepot avoirDepot;

    /** Un PDF prêt à servir. */
    public record Document(String nomFichier, byte[] octets) {
    }

    /** Numéros des pièces émises pour une commande ; les avoirs couvrent toutes ses factures. */
    public record Pieces(String numeroFacture, List<String> numerosAvoirs, List<String> numerosComplementaires) {
        public static final Pieces AUCUNE = new Pieces(null, List.of(), List.of());
    }

    // ------------------------------------------------------------------ par lien de suivi

    @Transactional(readOnly = true)
    public Document factureParJeton(String jeton) {
        return facture(parJeton(jeton));
    }

    @Transactional(readOnly = true)
    public Document avoirParJeton(String jeton, String numeroAvoir) {
        return avoir(parJeton(jeton), numeroAvoir);
    }

    // ------------------------------------------------------------------ par compte client

    @Transactional(readOnly = true)
    public Document factureDuCompte(String numeroCommande, long utilisateurId) {
        return facture(duCompte(numeroCommande, utilisateurId));
    }

    @Transactional(readOnly = true)
    public Document avoirDuCompte(String numeroCommande, long utilisateurId, String numeroAvoir) {
        return avoir(duCompte(numeroCommande, utilisateurId), numeroAvoir);
    }

    // ------------------------------------------------------------------ factures complémentaires

    @Transactional(readOnly = true)
    public Document complementaireParJeton(String jeton, String numeroFacture) {
        return complementaire(parJeton(jeton), numeroFacture);
    }

    @Transactional(readOnly = true)
    public Document complementaireDuCompte(String numeroCommande, long utilisateurId, String numeroFacture) {
        return complementaire(duCompte(numeroCommande, utilisateurId), numeroFacture);
    }

    // ------------------------------------------------------------------ personnel

    @Transactional(readOnly = true)
    public Document facturePourPersonnel(String numeroFacture) {
        byte[] pdf = factureDepot.pdf(numeroFacture)
                .orElseThrow(() -> new RessourceIntrouvableException("Facture", numeroFacture));
        return new Document(numeroFacture + ".pdf", pdf);
    }

    @Transactional(readOnly = true)
    public Document avoirPourPersonnel(String numeroAvoir) {
        byte[] pdf = avoirDepot.pdf(numeroAvoir)
                .orElseThrow(() -> new RessourceIntrouvableException("Avoir", numeroAvoir));
        return new Document(numeroAvoir + ".pdf", pdf);
    }

    /** Numéros de la facture et des avoirs d'une commande (pour la page de suivi et l'espace client). */
    @Transactional(readOnly = true)
    public Pieces piecesDe(Commande commande) {
        Optional<FactureDepot.FactureArchivee> facture = factureDepot.trouverParCommande(commande.getId());
        if (facture.isEmpty()) {
            return Pieces.AUCUNE;
        }
        return new Pieces(facture.get().numero(), avoirsDe(commande).stream().map(AvoirDepot.AvoirArchive::numero).toList(),
                factureDepot.complementaires(commande.getId()).stream().map(FactureDepot.FactureArchivee::numero).toList());
    }

    private List<AvoirDepot.AvoirArchive> avoirsDe(Commande commande) {
        return Stream.concat(factureDepot.trouverParCommande(commande.getId()).stream(),
                        factureDepot.complementaires(commande.getId()).stream())
                .flatMap(f -> avoirDepot.parFacture(f.id()).stream()).toList();
    }

    // ------------------------------------------------------------------ interne

    private Commande parJeton(String jeton) {
        if (jeton == null || !FORMAT_JETON.matcher(jeton).matches()) {
            throw introuvable();
        }
        return commandeDepot.findByEmpreinteJetonSuivi(GenerateurJetons.empreinte(jeton))
                .orElseThrow(DocumentsCommandeService::introuvable);
    }

    private Commande duCompte(String numeroCommande, long utilisateurId) {
        Commande commande = commandeDepot.findByNumero(numeroCommande)
                .orElseThrow(DocumentsCommandeService::introuvable);
        if (commande.getUtilisateur() == null || commande.getUtilisateur().getId() != utilisateurId) {
            throw introuvable();
        }
        return commande;
    }

    private Document facture(Commande commande) {
        var facture = factureDepot.trouverParCommande(commande.getId()).orElseThrow(DocumentsCommandeService::introuvable);
        byte[] pdf = factureDepot.pdf(facture.numero()).orElseThrow(DocumentsCommandeService::introuvable);
        return new Document(facture.numero() + ".pdf", pdf);
    }

    private Document complementaire(Commande commande, String numeroFacture) {
        boolean appartient = factureDepot.complementaires(commande.getId()).stream()
                .anyMatch(f -> f.numero().equals(numeroFacture));
        if (!appartient) {
            throw introuvable();
        }
        byte[] pdf = factureDepot.pdf(numeroFacture).orElseThrow(DocumentsCommandeService::introuvable);
        return new Document(numeroFacture + ".pdf", pdf);
    }

    private Document avoir(Commande commande, String numeroAvoir) {
        // L'avoir doit porter sur une facture de CETTE commande
        if (avoirsDe(commande).stream().noneMatch(a -> a.numero().equals(numeroAvoir))) {
            throw introuvable();
        }
        byte[] pdf = avoirDepot.pdf(numeroAvoir).orElseThrow(DocumentsCommandeService::introuvable);
        return new Document(numeroAvoir + ".pdf", pdf);
    }

    private static RessourceIntrouvableException introuvable() {
        return new RessourceIntrouvableException("Document", "demandé");
    }
}
