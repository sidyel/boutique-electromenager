package sn.boutique.commande.facture;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.commande.facture.FactureDepot.FactureArchivee;
import sn.boutique.commande.facture.FactureDepot.NouvelleFacture;
import sn.boutique.commande.facture.FactureDepot.NouvelleLigne;
import sn.boutique.commande.facture.FactureDepot.TypeLigne;
import sn.boutique.commande.modele.AdresseLivraison;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.contenu.modele.RegimeTva;

/**
 * Émission de la facture d'une commande, <strong>dans la transaction appelante</strong> (paiement en ligne confirmé,
 * livraison avec encaissement) : numéro, lignes, montants, PDF et événement sont validés ou annulés ensemble, donc
 * aucun numéro perdu et aucune commande payée sans facture.
 * <p>
 * Tout est <strong>figé à l'émission</strong> : vendeur (raison sociale, NINEA, RCCM, siège), régime et taux de TVA,
 * client, lignes, montants, et le PDF lui-même (octets conservés). Modifier ensuite les paramètres du site, le
 * catalogue ou le client ne change rien à une facture émise ; la base interdit d'ailleurs toute modification.
 * <p>
 * Idempotent : une commande n'a qu'une facture ; un second appel renvoie la première.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmissionFactureService {

    private final FactureDepot factureDepot;
    private final CompteurDocumentService compteur;
    private final ParametresSiteDepot parametresDepot;
    private final RenduPdfService rendu;
    private final VentesProduitService ventes;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    /** Publié à l'émission (dans la transaction) : l'envoi par e-mail se fait après validation. */
    public record FactureEmise(long factureId, long commandeId, String numero) {
    }

    /**
     * @param commande         commande verrouillée par l'appelant
     * @param precisionPaiement précision du moyen de paiement imprimée sur la facture (« espèces », « Wave au
     *                         livreur »), ou null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public FactureArchivee emettre(Commande commande, String precisionPaiement) {
        var existante = factureDepot.trouverParCommande(commande.getId());
        if (existante.isPresent()) {
            return existante.get();
        }
        ParametresSite site = parametresDepot.lire();
        RegimeTva regime = site.getFactureRegimeTva();
        // Taux figé sur les lignes à la commande (un changement de taux ne touche pas une commande déjà passée) ;
        // les commandes antérieures, sans taux sur leurs lignes, prennent le réglage du jour. Un vendeur qui n'est plus
        // assujetti au moment de la facture n'en facture pas : la facture ne porte alors aucune TVA.
        int tauxBp = regime != RegimeTva.ASSUJETTI ? 0 : tauxFige(commande).orElse(site.getFactureTauxTvaBp());

        List<Montants> montants = montants(commande, tauxBp);
        long totalTtc = montants.stream().mapToLong(Montants::ttc).sum();
        long totalTva = montants.stream().mapToLong(Montants::tva).sum();
        long totalHt = totalTtc - totalTva;
        if (totalTtc != commande.getTotal()) {
            throw new IllegalStateException("Incohérence de la commande %s : lignes %d FCFA, total %d FCFA"
                    .formatted(commande.getNumero(), totalTtc, commande.getTotal()));
        }

        Instant maintenant = horloge.instant();
        String numero = compteur.prochainNumero(TypeDocument.FACTURE);
        List<NouvelleLigne> lignes = lignes(commande, montants);
        String libelleMode = libelleMode(commande.getModePaiement(), precisionPaiement);
        String adresseClient = adresseClient(commande);
        String nomClient = nomClient(commande);

        var vendeur = new PieceImprimable.Vendeur(site.getFactureRaisonSociale(), site.getFactureNinea(),
                site.getFactureRccm(), site.getFactureAdresseSiege());
        var client = new PieceImprimable.Client(nomClient, commande.getTelephoneClient(), commande.getEmailClient(),
                adresseClient);
        var piece = new PieceImprimable("Facture", numero, maintenant, commande.getNumero(), null, null, vendeur,
                client, libelleMode, regime, site.getFactureTauxTvaBp(), site.getFactureMentionTva(),
                lignes.stream().map(EmissionFactureService::versLigneImprimee).toList(), totalTtc, totalHt, totalTva,
                null, reglements(commande, totalTtc));
        byte[] pdf = rendu.rendre(piece);

        long id = factureDepot.inserer(new NouvelleFacture(numero, commande.getId(), maintenant,
                site.getFactureRaisonSociale(), site.getFactureNinea(), site.getFactureRccm(),
                site.getFactureAdresseSiege(), regime, site.getFactureTauxTvaBp(), site.getFactureMentionTva(),
                nomClient, commande.getTelephoneClient(), commande.getEmailClient(), adresseClient,
                commande.getModePaiement().name(), totalTtc, totalHt, totalTva, pdf, sha256(pdf), lignes, false));
        ventes.compterFacture(id);
        evenements.publishEvent(new FactureEmise(id, commande.getId(), numero));
        log.info("Facture {} émise pour la commande {} ({} FCFA)", numero, commande.getNumero(), totalTtc);
        return factureDepot.trouverParCommande(commande.getId()).orElseThrow();
    }

    /**
     * Facture complémentaire des suppléments constatés et encaissés sur place : la facture déjà émise n'est jamais
     * modifiée, la numérotation reste continue. Modèle à faire valider par le comptable (docs/ENGAGEMENTS.md).
     *
     * @param supplements lignes tout juste ajoutées à la commande (verrouillée et enregistrée par l'appelant)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public FactureArchivee emettreComplementaire(Commande commande, List<LigneCommande> supplements, String precisionPaiement) {
        ParametresSite site = parametresDepot.lire();
        RegimeTva regime = site.getFactureRegimeTva();
        int tauxBp = regime == RegimeTva.ASSUJETTI ? site.getFactureTauxTvaBp() : 0;
        List<CalculFacture.Part> parts = CalculFacture.extraireTva(
                supplements.stream().map(LigneCommande::getTotalLigne).toList(), tauxBp);
        List<NouvelleLigne> lignes = new ArrayList<>();
        for (int i = 0; i < supplements.size(); i++) {
            LigneCommande a = supplements.get(i);
            long tva = parts.get(i).tva();
            lignes.add(new NouvelleLigne(typeFacture(a), a.getId(), a.getSku(), a.getNomProduit(), a.getQuantite(),
                    a.getPrixUnitaire(), a.getTotalLigne(), 0, a.getTotalLigne(), a.getTotalLigne() - tva, tva));
        }
        long totalTtc = lignes.stream().mapToLong(NouvelleLigne::totalTtc).sum();
        long totalTva = lignes.stream().mapToLong(NouvelleLigne::montantTva).sum();

        Instant maintenant = horloge.instant();
        String numero = compteur.prochainNumero(TypeDocument.FACTURE);
        var vendeur = new PieceImprimable.Vendeur(site.getFactureRaisonSociale(), site.getFactureNinea(),
                site.getFactureRccm(), site.getFactureAdresseSiege());
        var client = new PieceImprimable.Client(nomClient(commande), commande.getTelephoneClient(), commande.getEmailClient(),
                adresseClient(commande));
        String mode = libelleMode(ModePaiement.A_LA_LIVRAISON, precisionPaiement);
        var piece = new PieceImprimable("Facture complémentaire", numero, maintenant, commande.getNumero(), null, null,
                vendeur, client, mode, regime, site.getFactureTauxTvaBp(), site.getFactureMentionTva(),
                lignes.stream().map(EmissionFactureService::versLigneImprimee).toList(), totalTtc, totalTtc - totalTva, totalTva);
        byte[] pdf = rendu.rendre(piece);
        long id = factureDepot.inserer(new NouvelleFacture(numero, commande.getId(), maintenant,
                site.getFactureRaisonSociale(), site.getFactureNinea(), site.getFactureRccm(),
                site.getFactureAdresseSiege(), regime, site.getFactureTauxTvaBp(), site.getFactureMentionTva(),
                client.nom(), commande.getTelephoneClient(), commande.getEmailClient(), client.adresse(),
                ModePaiement.A_LA_LIVRAISON.name(), totalTtc, totalTtc - totalTva, totalTva, pdf, sha256(pdf), lignes, true));
        evenements.publishEvent(new FactureEmise(id, commande.getId(), numero));
        log.info("Facture complémentaire {} émise pour la commande {} ({} FCFA)", numero, commande.getNumero(), totalTtc);
        return factureDepot.trouverParNumero(numero).orElseThrow();
    }

    /**
     * Versements déjà reçus d'une commande payée en plusieurs fois (acompte et solde d'un devis compris), avec leur
     * numéro de reçu ; {@code null} pour les autres commandes. Le total à payer reste celui de la facture : le reste dû
     * est ce qui n'a pas encore été versé au moment de l'émission.
     */
    private PieceImprimable.Reglements reglements(Commande commande, long totalTtc) {
        if (!commande.getModePaiement().parVersements()) {
            return null;
        }
        var versements = jdbc.sql("""
                        select libelle, (date_paiement at time zone 'Africa/Dakar')::date, moyen, recu_numero, montant
                          from echeance_commande
                         where commande_id = :c and statut = 'PAYEE' and recu_numero is not null
                         order by rang
                        """).param("c", commande.getId())
                .query((rs, i) -> new PieceImprimable.Versement(rs.getString(1),
                        rs.getDate(2).toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                        moyenLisible(rs.getString(3)), rs.getString(4), rs.getLong(5)))
                .list();
        if (versements.isEmpty()) {
            return null;
        }
        long verse = versements.stream().mapToLong(PieceImprimable.Versement::montant).sum();
        return new PieceImprimable.Reglements(versements, verse, Math.max(0, totalTtc - verse));
    }

    private static String moyenLisible(String moyen) {
        return switch (moyen) {
            case "ESPECES" -> "espèces";
            case "VIREMENT" -> "virement";
            case "WAVE" -> "Wave";
            case "ORANGE_MONEY" -> "Orange Money";
            case "PAYDUNYA" -> "paiement en ligne";
            default -> moyen;
        };
    }

    /** TTC net et TVA de chaque ligne : les articles puis, s'il y en a, la livraison. */
    private record Montants(long brut, long remise, long ttc, long tva) {
    }

    private static List<Montants> montants(Commande commande, int tauxBp) {
        // type-ligne: tous — toutes les lignes sont facturées ; seule la remise est réservée aux produits
        List<LigneCommande> articles = commande.getLignes();
        // La remise d'un devis porte sur l'ensemble de ses lignes (pose et fournitures comprises)
        java.util.function.Predicate<LigneCommande> eligible = commande.getModePaiement() == ModePaiement.SUR_DEVIS
                ? l -> true : EmissionFactureService::remisable;
        long totalProduits = articles.stream().filter(eligible).mapToLong(LigneCommande::getTotalLigne).sum();
        long frais = commande.getFraisLivraison();
        // La remise (code promo) ne porte que sur les lignes qui y ont droit, au prorata ; l'excédent sur la livraison
        long remiseTotale = Math.min(commande.getRemise(), totalProduits + frais);
        long remiseArticles = Math.min(remiseTotale, totalProduits);
        long remiseLivraison = remiseTotale - remiseArticles;

        long[] remises = CalculFacture.repartir(remiseArticles,
                articles.stream().map(l -> eligible.test(l) ? l.getTotalLigne() : 0L).toList());
        List<Long> bruts = new ArrayList<>();
        List<Long> remisesLignes = new ArrayList<>();
        List<Long> ttc = new ArrayList<>();
        for (int i = 0; i < articles.size(); i++) {
            long brut = articles.get(i).getTotalLigne();
            bruts.add(brut);
            remisesLignes.add(remises[i]);
            ttc.add(brut - remises[i]);
        }
        if (frais > 0) {
            bruts.add(frais);
            remisesLignes.add(remiseLivraison);
            ttc.add(frais - remiseLivraison);
        }
        List<CalculFacture.Part> parts = CalculFacture.extraireTva(ttc, tauxBp);
        List<Montants> resultat = new ArrayList<>();
        for (int i = 0; i < ttc.size(); i++) {
            resultat.add(new Montants(bruts.get(i), remisesLignes.get(i), ttc.get(i), parts.get(i).tva()));
        }
        return resultat;
    }

    /**
     * Hors pack, les produits seulement. Un composant de pack n'a de remise que si le code l'autorisait à la commande,
     * prestations comprises : la remise a été calculée sur le prix entier du pack.
     */
    private static boolean remisable(LigneCommande ligne) {
        return ligne.getPackCommande() == null ? ligne.estProduit() : ligne.getPackCommande().isRemiseAutorisee();
    }

    private static List<NouvelleLigne> lignes(Commande commande, List<Montants> montants) {
        List<NouvelleLigne> lignes = new ArrayList<>();
        // type-ligne: tous
        List<LigneCommande> articles = commande.getLignes();
        for (int i = 0; i < montants.size(); i++) {
            Montants m = montants.get(i);
            if (i < articles.size()) {
                LigneCommande a = articles.get(i);
                String designation = a.getLibelleVariante() == null || a.getLibelleVariante().isBlank()
                        ? a.getNomProduit() : a.getNomProduit() + " – " + a.getLibelleVariante();
                lignes.add(new NouvelleLigne(typeFacture(a), a.getId(), a.getSku(), designation, a.getQuantite(),
                        a.getPrixUnitaire(), m.brut(), m.remise(), m.ttc(), m.ttc() - m.tva(), m.tva(),
                        a.getPackCommande() == null ? null : a.getPackCommande().intitule()));
            } else {
                String zone = commande.getZoneLivraison() == null ? "" : " – " + commande.getZoneLivraison().getNom();
                lignes.add(new NouvelleLigne(TypeLigne.LIVRAISON, null, null, "Livraison" + zone, 1, m.brut(),
                        m.brut(), m.remise(), m.ttc(), m.ttc() - m.tva(), m.tva()));
            }
        }
        return lignes;
    }

    /** Taux commun à toutes les lignes, s'il est figé partout. */
    static java.util.OptionalInt tauxFige(Commande commande) {
        // type-ligne: tous
        var taux = commande.getLignes().stream().map(LigneCommande::getTauxTvaBp).distinct().toList();
        return taux.size() == 1 && taux.get(0) != null ? java.util.OptionalInt.of(taux.get(0)) : java.util.OptionalInt.empty();
    }

    /** PRODUIT devient ARTICLE (les factures déjà émises gardent ce nom) ; les autres types portent le leur. */
    static TypeLigne typeFacture(LigneCommande ligne) {
        return switch (ligne.getType()) {
            case PRODUIT -> TypeLigne.ARTICLE;
            case PRESTATION -> TypeLigne.PRESTATION;
            case SUPPLEMENT -> TypeLigne.SUPPLEMENT;
            case FRAIS -> TypeLigne.FRAIS;
            case LIBRE -> TypeLigne.LIBRE;
        };
    }

    private static PieceImprimable.Ligne versLigneImprimee(NouvelleLigne l) {
        return new PieceImprimable.Ligne(l.sku(), l.designation(), l.quantite(), l.prixUnitaireTtc(), l.remiseTtc(),
                l.totalTtc(), l.totalHt(), l.montantTva(), l.groupe());
    }

    private static String nomClient(Commande commande) {
        if (commande.getNomClient() != null && !commande.getNomClient().isBlank()) {
            return commande.getNomClient();
        }
        AdresseLivraison adresse = commande.getAdresseLivraison();
        return adresse == null ? null : adresse.getNomComplet();
    }

    private static String adresseClient(Commande commande) {
        AdresseLivraison a = commande.getAdresseLivraison();
        if (a == null) {
            return null;
        }
        String texte = String.join(", ", Stream.of(a.getAdresseLigne(), a.getQuartier(), a.getVille())
                .filter(Objects::nonNull).filter(s -> !s.isBlank()).toList());
        return texte.isBlank() ? null : texte;
    }

    static String libelleMode(ModePaiement mode, String precision) {
        String base = switch (mode) {
            case MOBILE_MONEY -> "Paiement en ligne (mobile money)";
            case CARTE_BANCAIRE -> "Paiement en ligne (carte bancaire)";
            case A_LA_LIVRAISON -> "Paiement à la livraison";
            case SUR_DEVIS -> "Sur devis (acompte puis solde)";
            case ACOMPTE_SOLDE -> "Acompte puis solde";
            case ECHELONNE -> "Paiement en plusieurs fois";
            case WAVE -> "Wave";
            case ORANGE_MONEY -> "Orange Money";
            default -> mode.name();
        };
        return precision == null || precision.isBlank() ? base : base + " : " + precision;
    }

    private static String sha256(byte[] octets) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(octets));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
