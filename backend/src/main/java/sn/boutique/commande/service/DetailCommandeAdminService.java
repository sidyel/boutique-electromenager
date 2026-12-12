package sn.boutique.commande.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.facture.AvoirDepot;
import sn.boutique.commande.facture.FactureDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.MotifAnnulation;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Fiche d'une commande pour le service client (écran de confirmation sur téléphone) : contenu, historique du numéro
 * de téléphone pour repérer les fausses commandes, liens d'appel et WhatsApp avec le message prérempli des paramètres.
 */
@Service
@RequiredArgsConstructor
public class DetailCommandeAdminService {

    private static final int AUTRES_COMMANDES_AFFICHEES = 10;

    private final CommandeDepot commandeDepot;
    private final ParametresSiteDepot parametresDepot;
    private final FactureDepot factureDepot;
    private final AvoirDepot avoirDepot;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    /** {@code pack} : en-tête du pack dont la ligne est un composant, ou null. */
    public record Ligne(String nom, String variante, String sku, int quantite, long prixUnitaire, long total, String pack) {
    }

    public record EtapeHistorique(Instant date, StatutCommande ancienStatut, StatutCommande nouveauStatut, String auteur,
                                  String commentaire) {
    }

    public record AutreCommande(String numero, Instant date, StatutCommande statut, long total,
                                MotifAnnulation motifAnnulation) {
    }

    /** Ce que le numéro a déjà commandé : de quoi décider de confirmer ou non. */
    public record HistoriqueClient(long autres, long livrees, long annulees, long injoignables, long faussesAdresses,
                                   long enCours, List<AutreCommande> recentes) {
    }

    /** Liens {@code tel:} et {@code https://wa.me/…} : un toucher ouvre directement l'application. */
    public record Contact(String telephone, String lienAppel, String lienWhatsapp, String messageWhatsapp) {
    }

    /** Ligne de facture avec ce qui a déjà été crédité : de quoi composer un retour (la livraison est une ligne de type LIVRAISON). */
    public record LigneFacture(int rang, String type, String designation, String sku, int quantite, int deja, int restante,
                               long prixUnitaireTtc, long totalTtc, String groupe) {
    }

    public record FactureFiche(String numero, long totalTtc, List<LigneFacture> lignes) {
    }

    public record AvoirFiche(String numero, Instant date, String motif, long totalTtc) {
    }

    /** Facture complémentaire (suppléments sur place) avec ses propres avoirs. */
    public record ComplementaireFiche(FactureFiche facture, List<AvoirFiche> avoirs) {
    }

    /** Écart d'encaissement : {@code montant} restant à régulariser (0 : rien), {@code regulariseLe} si soldé. */
    public record EcartFiche(long montant, Instant regulariseLe, Long perteMontant, String perteMotif, Instant perteLe) {
    }

    /** Argent à remettre (ou déjà remis) au client en main propre. */
    public record RemiseFiche(long id, String avoir, long montant, String statut) {
    }

    public record PaiementFiche(long id, String fournisseur, String statut, long montant, Long montantARembourser) {
    }

    public record Detail(String numero, Instant dateCreation, Instant expireLe, StatutCommande statut, String nomClient,
                         String emailClient, String modeLivraison, String modePaiement, String adresse, long sousTotal,
                         long fraisLivraison, long remise, long total, String codePromo, MotifAnnulation motifAnnulation,
                         String precisionAnnulation, List<Ligne> lignes, List<EtapeHistorique> historique,
                         HistoriqueClient client, Contact contact, FactureFiche facture, List<AvoirFiche> avoirs,
                         EcartFiche ecart, List<PaiementFiche> paiements, List<RemiseFiche> remises,
                         List<ComplementaireFiche> complementaires, boolean acompteAttendu) {
    }

    @Transactional(readOnly = true)
    public Detail detail(String numero) {
        Commande c = commandeDepot.findByNumero(numero)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
        return new Detail(c.getNumero(), c.getDateCreation(), c.getExpireLe(), c.getStatut(), c.getNomClient(),
                c.getEmailClient(), c.getModeLivraison().name(), c.getModePaiement().name(), adresse(c), c.getSousTotal(),
                c.getFraisLivraison(), c.getRemise(), c.getTotal(), c.getCodePromo(), c.getMotifAnnulation(),
                c.getPrecisionAnnulation(),
                // type-ligne: tous
                c.getLignes().stream().map(l -> new Ligne(l.getNomProduit(), l.getLibelleVariante(), l.getSku(),
                        l.getQuantite(), l.getPrixUnitaire(), l.getTotalLigne(),
                        l.getPackCommande() == null ? null : l.getPackCommande().intitule())).toList(),
                c.getHistorique().stream().map(h -> new EtapeHistorique(h.getDateCreation(), h.getAncienStatut(),
                        h.getNouveauStatut(), h.getAuteur(), h.getCommentaire())).toList(),
                historiqueClient(c), contact(c), factureFiche(c), avoirs(c),
                new EcartFiche(c.getEcartRegulariseLe() == null ? c.getEcartEncaissement() : 0, c.getEcartRegulariseLe(),
                        c.getEcartPerteMontant(), c.getEcartPerteMotif(), c.getEcartPerteLe()),
                c.getPaiements().stream().map(p -> new PaiementFiche(p.getId(), p.getFournisseur().name(),
                        p.getStatut().name(), p.getMontant(), p.getMontantARembourser())).toList(),
                remises(c), factureDepot.complementaires(c.getId()).stream()
                        .map(f -> new ComplementaireFiche(fiche(f), avoirsDe(f.id()))).toList(),
                acompteAttendu(c));
    }

    /** Devis avec acompte pas encore versé : la confirmation passe par le versement, pas par un appel. */
    private boolean acompteAttendu(Commande c) {
        return c.getStatut() == StatutCommande.EN_ATTENTE_CONFIRMATION && jdbc
                .sql("select exists (select 1 from devis where commande_id = :c and acompte_pourcent > 0)")
                .param("c", c.getId()).query(Boolean.class).single();
    }

    private FactureFiche factureFiche(Commande c) {
        return factureDepot.trouverParCommande(c.getId()).map(this::fiche).orElse(null);
    }

    private FactureFiche fiche(FactureDepot.FactureArchivee f) {
        var credites = avoirDepot.creditesParLigne(f.id());
        List<LigneFacture> lignes = factureDepot.lignes(f.id()).stream().map(l -> {
            var credit = credites.get(l.id());
            int deja = credit == null ? 0 : credit.quantite();
            return new LigneFacture(l.rang(), l.type().name(), l.designation(), l.sku(), l.quantite(), deja,
                    l.quantite() - deja, l.prixUnitaireTtc(), l.totalTtc(), l.groupe());
        }).toList();
        return new FactureFiche(f.numero(), f.totalTtc(), lignes);
    }

    private List<RemiseFiche> remises(Commande c) {
        return jdbc.sql("select id, avoir_numero, montant, statut from remise_client where commande_id = :c order by id")
                .param("c", c.getId())
                .query((rs, i) -> new RemiseFiche(rs.getLong("id"), rs.getString("avoir_numero"), rs.getLong("montant"),
                        rs.getString("statut"))).list();
    }

    private List<AvoirFiche> avoirs(Commande c) {
        return factureDepot.trouverParCommande(c.getId()).map(f -> avoirsDe(f.id())).orElse(List.of());
    }

    private List<AvoirFiche> avoirsDe(long factureId) {
        return avoirDepot.parFacture(factureId).stream()
                .map(a -> new AvoirFiche(a.numero(), a.dateEmission(), a.motif(), a.totalTtc())).toList();
    }

    private HistoriqueClient historiqueClient(Commande c) {
        long livrees = 0;
        long annulees = 0;
        long injoignables = 0;
        long faussesAdresses = 0;
        long enCours = 0;
        long autres = 0;
        for (Object[] ligne : commandeDepot.repartitionDuTelephone(c.getTelephoneClient(), c.getNumero())) {
            StatutCommande statut = (StatutCommande) ligne[0];
            MotifAnnulation motif = (MotifAnnulation) ligne[1];
            long nombre = (Long) ligne[2];
            autres += nombre;
            switch (statut) {
                case LIVREE -> livrees += nombre;
                case ANNULEE -> {
                    annulees += nombre;
                    if (motif == MotifAnnulation.CLIENT_INJOIGNABLE) {
                        injoignables += nombre;
                    } else if (motif == MotifAnnulation.FAUX_NUMERO) {
                        faussesAdresses += nombre;
                    }
                }
                case EN_ATTENTE_CONFIRMATION, EN_ATTENTE_PAIEMENT, CONFIRMEE, PAYEE, EN_PREPARATION, EXPEDIEE ->
                        enCours += nombre;
                default -> {
                }
            }
        }
        List<AutreCommande> recentes = commandeDepot
                .autresCommandesDuTelephone(c.getTelephoneClient(), c.getNumero(),
                        PageRequest.of(0, AUTRES_COMMANDES_AFFICHEES))
                .stream().map(o -> new AutreCommande(o.getNumero(), o.getDateCreation(), o.getStatut(), o.getTotal(),
                        o.getMotifAnnulation())).toList();
        return new HistoriqueClient(autres, livrees, annulees, injoignables, faussesAdresses, enCours, recentes);
    }

    /** Message WhatsApp : le modèle des paramètres, avec [nom du site], [prenom] et [numero] remplacés. */
    private Contact contact(Commande c) {
        ParametresSite parametres = parametresDepot.findById(ParametresSite.ID_UNIQUE).orElse(null);
        String modele = parametres == null ? "Bonjour, nous vous contactons pour confirmer votre commande n° [numero]."
                : parametres.getMessageWhatsappConfirmation();
        String nomSite = parametres == null ? "" : parametres.getNomSite();
        String prenom = SuiviCommandeService.prenom(c.getNomClient());
        String message = modele.replace("[nom du site]", nomSite).replace("[prenom]", prenom == null ? "" : prenom)
                .replace("[numero]", c.getNumero());
        String telephone = c.getTelephoneClient();
        String texte = URLEncoder.encode(message, StandardCharsets.UTF_8).replace("+", "%20");
        return new Contact(telephone, "tel:" + telephone, "https://wa.me/" + telephone.replace("+", "") + "?text=" + texte,
                message);
    }

    private static String adresse(Commande c) {
        var a = c.getAdresseLivraison();
        if (a == null) {
            return null;
        }
        return Stream.of(a.getAdresseLigne(), a.getQuartier(), a.getVille(), a.getPointDeRepere())
                .filter(t -> t != null && !t.isBlank()).collect(Collectors.joining(", "));
    }

    /** Signature de la file d'un statut, pour l'ETag de la liste (actualisation toutes les 30 s sans retransférer). */
    @Transactional(readOnly = true)
    public String signature(StatutCommande statut) {
        Object[] ligne = commandeDepot.signatureDuStatut(statut).get(0);
        Instant derniere = (Instant) ligne[1];
        long marque = derniere == null ? 0 : derniere.getEpochSecond() * 1_000_000L + derniere.getNano() / 1_000;
        return ligne[0] + "-" + marque;
    }

    public Map<String, Long> statistiquesAnnulation(Instant depuis) {
        Map<String, Long> resultat = new LinkedHashMap<>();
        for (MotifAnnulation m : MotifAnnulation.values()) {
            resultat.put(m.name(), 0L);
        }
        for (Object[] l : commandeDepot.annulationsParMotif(depuis)) {
            resultat.put(((MotifAnnulation) l[0]).name(), (Long) l[1]);
        }
        return resultat;
    }
}
