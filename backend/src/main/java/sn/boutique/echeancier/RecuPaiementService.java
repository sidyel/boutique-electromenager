package sn.boutique.echeancier;

import java.time.Instant;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.commande.facture.PieceImprimable;
import sn.boutique.commande.facture.RenduPdfService;
import sn.boutique.contenu.modele.RegimeTva;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/** Reçu de paiement en PDF, numéroté (REC-2026-000001) : une preuve de versement, pas une facture. */
@Service
@RequiredArgsConstructor
public class RecuPaiementService {

    public record Recu(String nomFichier, byte[] contenu) {
    }

    private final JdbcClient jdbc;
    private final RenduPdfService rendu;

    /** Reçu d'un versement reçu de la commande ; 404 si le numéro n'est pas celui d'un versement de cette commande. */
    @Transactional(readOnly = true)
    public Recu recu(long commandeId, String numeroRecu) {
        record Versement(String commande, String nom, String telephone, String email, String libelle, long montant,
                         Instant date, String moyen, String reference, int sur) {
        }
        Versement v = jdbc.sql("""
                        select c.numero, c.nom_client, c.telephone_client, c.email_client, e.libelle, e.montant,
                               e.date_paiement, e.moyen, e.reference,
                               (select count(*) from echeance_commande t where t.commande_id = c.id and t.statut <> 'ANNULEE')
                          from echeance_commande e join commande c on c.id = e.commande_id
                         where c.id = :c and e.recu_numero = :r and e.statut = 'PAYEE'
                        """)
                .param("c", commandeId).param("r", numeroRecu)
                .query((rs, i) -> new Versement(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getLong(6), rs.getObject(7, java.time.OffsetDateTime.class).toInstant(),
                        rs.getString(8), rs.getString(9), rs.getInt(10)))
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Reçu", numeroRecu));
        record Vendeur(String raisonSociale, String ninea, String rccm, String adresse) {
        }
        Vendeur vendeur = jdbc.sql("""
                        select facture_raison_sociale, facture_ninea, facture_rccm, facture_adresse_siege
                          from parametres_site where id = 1
                        """)
                .query((rs, i) -> new Vendeur(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4))).single();
        String moyen = switch (v.moyen()) {
            case "WAVE" -> "Wave";
            case "ORANGE_MONEY" -> "Orange Money";
            case "VIREMENT" -> "Virement";
            case "ESPECES" -> "Espèces";
            default -> "Paiement en ligne";
        };
        String designation = v.libelle() + (v.reference() == null ? "" : " (réf. " + v.reference() + ")");
        PieceImprimable piece = new PieceImprimable("Reçu de paiement", numeroRecu, v.date(), v.commande(), null, null,
                new PieceImprimable.Vendeur(vendeur.raisonSociale(), vendeur.ninea(), vendeur.rccm(), vendeur.adresse()),
                new PieceImprimable.Client(v.nom(), v.telephone(), v.email(), ""), moyen, RegimeTva.NON_APPLICABLE, 0,
                "Ce reçu atteste d'un versement. Il n'est pas une facture : la facture est émise à la livraison, pour le total de la commande.",
                List.of(new PieceImprimable.Ligne("", designation, 1, v.montant(), 0, v.montant(), v.montant(), 0)),
                v.montant(), v.montant(), 0);
        return new Recu(numeroRecu + ".pdf", rendu.rendre(piece));
    }
}
