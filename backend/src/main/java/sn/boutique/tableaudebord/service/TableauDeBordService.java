package sn.boutique.tableaudebord.service;

import sn.boutique.pack.depot.PackDepot;
import sn.boutique.pack.service.EtatPack;
import sn.boutique.tableaudebord.dto.TableauDeBord.VentePack;
import java.net.URI;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.service.PlanningTechniciensService;
import sn.boutique.commande.modele.MotifAnnulation;
import sn.boutique.noyau.alerte.SuiviQuotaEmail;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.tableaudebord.dto.TableauDeBord.Action;
import sn.boutique.tableaudebord.dto.TableauDeBord.Actions;
import sn.boutique.tableaudebord.dto.TableauDeBord.AnnulationsLivraison;
import sn.boutique.tableaudebord.dto.TableauDeBord.Chiffres;
import sn.boutique.tableaudebord.dto.TableauDeBord.Commandes;
import sn.boutique.tableaudebord.dto.TableauDeBord.Encaissements;
import sn.boutique.tableaudebord.dto.TableauDeBord.MotifCompte;
import sn.boutique.tableaudebord.dto.TableauDeBord.Paniers;
import sn.boutique.tableaudebord.dto.TableauDeBord.PointSerie;
import sn.boutique.tableaudebord.dto.TableauDeBord.Serie;
import sn.boutique.tableaudebord.dto.TableauDeBord.VenteProduit;
import sn.boutique.tableaudebord.dto.TableauDeBord.VenteSource;

/**
 * Tableau de bord (6g). Deux volets :
 * <ul>
 *   <li><strong>Actions à faire</strong> : des compteurs sans période, limités à ce que le rôle peut traiter (un compteur
 *       n'est jamais montré à qui ne pourrait pas ouvrir l'écran correspondant) ;</li>
 *   <li><strong>Chiffres</strong> sur une période choisie (administration seulement : chiffre d'affaires).</li>
 * </ul>
 * <h2>Définitions (reprises à l'écran)</h2>
 * <ul>
 *   <li><em>Commande passée</em> : commande créée sur la période, hors paiement en ligne jamais abouti (en attente de paiement,
 *       ou expirée sans paiement). <em>Retenue</em> : passée et ni annulée ni remboursée.</li>
 *   <li><em>CA encaissé net d'avoirs</em> : argent réellement reçu sur la période (encaissements à la livraison + paiements
 *       en ligne reçus) moins les avoirs émis sur la même période, TTC. Ce n'est <strong>pas</strong> la valeur des commandes
 *       passées. Date d'un paiement en ligne : celle de sa confirmation (passage à PAYEE), pas de son initiation ; un paiement à la livraison est daté de son encaissement.</li>
 *   <li><em>Source</em> : {@code utm_source} s'il existe, sinon identifiant publicitaire (gclid : google, fbclid : facebook),
 *       sinon site référent (hors le site lui-même), sinon « direct ou inconnu ».</li>
 *   <li><em>Taux paniers → commandes</em> : commandes passées ÷ paniers modifiés sur la période (au moins les commandes
 *       elles-mêmes). Approximation : ce n'est pas un taux de conversion de visites.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class TableauDeBordService {

    /** Période maximale : un an. */
    static final int JOURS_MAX = 366;
    /** Au-delà, la série est regroupée par semaine : lisible sur un écran étroit. */
    static final int JOURS_PAR_SEMAINE = 62;
    private static final int MEILLEURES_VENTES = 10;
    private static final int SOURCES_AFFICHEES = 8;
    private static final String SANS_MOTIF = "NON_RENSEIGNE";
    private static final String DIRECT_OU_INCONNU = "direct ou inconnu";

    /** Commande passée : ni en attente de paiement, ni paiement en ligne expiré sans avoir abouti. */
    private static final String PASSEE = "c.statut <> 'EN_ATTENTE_PAIEMENT' and not (c.mode_paiement <> 'A_LA_LIVRAISON' "
            + "and c.statut = 'ANNULEE' and c.motif_annulation = 'DELAI_DEPASSE')";
    private static final String RETENUE = PASSEE + " and c.statut not in ('ANNULEE', 'REMBOURSEE')";

    /** Rôles autorisés à traiter chaque action : les mêmes que les gardes des écrans correspondants. */
    private static final Set<String> TOUS = Set.of("SERVICE_CLIENT", "GESTIONNAIRE_STOCK", "ADMIN", "SUPER_ADMIN");
    private static final Set<String> ADMINISTRATION = Set.of("ADMIN", "SUPER_ADMIN");
    private static final Set<String> RELATION_CLIENT = Set.of("SERVICE_CLIENT", "ADMIN", "SUPER_ADMIN");
    private static final Set<String> STOCK = Set.of("GESTIONNAIRE_STOCK", "ADMIN", "SUPER_ADMIN");

    private final JdbcClient jdbc;
    private final Clock horloge;
    private final ProprietesBoutique proprietesBoutique;
    private final SuiviQuotaEmail quotaEmails;
    private final PlanningTechniciensService planning;
    private final PackDepot packDepot;

    // ------------------------------------------------------------------------------------------------ actions

    @Transactional(readOnly = true)
    public Actions actions(String role) {
        Instant maintenant = horloge.instant();
        List<Action> actions = new ArrayList<>();
        if (TOUS.contains(role)) {
            actions.add(aConfirmer(maintenant));
        }
        if (ADMINISTRATION.contains(role)) {
            actions.add(ecarts());
            actions.add(remboursementsEnLigne(maintenant));
            actions.add(remboursementsEnMainPropre(maintenant));
            actions.add(argentTechniciens(maintenant));
            actions.add(paiementsAVerifier(maintenant));
            actions.add(conversionsEnEchec(maintenant));
            quotaEmails().ifPresent(actions::add);
            packsSansEconomie().ifPresent(actions::add);
        }
        if (RELATION_CLIENT.contains(role)) {
            planningTechniciens(maintenant).forEach(actions::add);
            actions.add(sav(maintenant));
            actions.add(messagesAAppeler(maintenant));
            actions.add(avis(maintenant));
        }
        if (STOCK.contains(role)) {
            actions.addAll(stocks());
        }
        return new Actions(maintenant, List.copyOf(actions));
    }

    private Action aConfirmer(Instant maintenant) {
        long[] l = jdbc.sql("select count(*) as n, min(date_creation) as plus_ancien from commande where statut = 'EN_ATTENTE_CONFIRMATION'")
                .query((rs, i) -> new long[] {rs.getLong("n"), jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("COMMANDES_A_CONFIRMER", "Commandes à confirmer", l[0], null, ancienneteOuNull(l), null, null,
                "/admin/commandes/a-confirmer");
    }

    /** Affichées seulement quand il y a quelque chose à faire dans le planning des techniciens. */
    private List<Action> planningTechniciens(Instant maintenant) {
        LocalDate aujourdhui = LocalDate.ofInstant(maintenant, Creneau.DAKAR);
        List<Action> actions = new ArrayList<>();
        long aReaffecter = planning.aReaffecter().size();
        if (aReaffecter > 0) {
            actions.add(new Action("INTERVENTIONS_A_REAFFECTER", "Interventions à réaffecter", aReaffecter, null, null, null,
                    null, "/admin/planning"));
        }
        long surcharges = planning.surcharges(aujourdhui, aujourdhui.plusDays(PlanningTechniciensService.HORIZON_ALERTES)).size();
        if (surcharges > 0) {
            actions.add(new Action("CRENEAUX_SURCHARGES", "Créneaux sans assez de techniciens", surcharges, null, null, null,
                    null, "/admin/planning"));
        }
        return actions;
    }

    /** Espèces encaissées sur place par les techniciens et pas encore remises. */
    private Action argentTechniciens(Instant maintenant) {
        long[] l = jdbc.sql("select count(*) as n, coalesce(sum(montant), 0) as montant, min(date_encaissement) as plus_ancien "
                        + "from encaissement_technicien where remise_id is null and moyen = 'ESPECES'")
                .query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("montant"),
                        jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("ARGENT_NON_REMIS", "Argent des techniciens non remis", l[0], l[1], l[0] == 0 ? null : l[2], null, null,
                "/admin/caisse");
    }

    /** Paiements mobiles déclarés par les techniciens, pas encore retrouvés sur le compte marchand. */
    private Action paiementsAVerifier(Instant maintenant) {
        long[] l = jdbc.sql("select count(*) as n, coalesce(sum(montant), 0) as montant, min(date_encaissement) as plus_ancien "
                        + "from encaissement_technicien where moyen <> 'ESPECES' and rapproche_le is null and remise_id is null")
                .query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("montant"),
                        jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("PAIEMENTS_A_VERIFIER", "Paiements mobiles à vérifier", l[0], l[1], l[0] == 0 ? null : l[2], null, null,
                "/admin/caisse");
    }

    /** Affiché seulement quand le quota d'e-mails du jour ou du mois approche. */
    private Optional<Action> quotaEmails() {
        SuiviQuotaEmail.Etat etat = quotaEmails.etat();
        if (!etat.seuilAtteint()) {
            return Optional.empty();
        }
        return Optional.of(new Action("QUOTA_EMAILS",
                "E-mails envoyés aujourd'hui" + (etat.quotaJour() > 0 ? " (quota " + etat.quotaJour() + ")" : ""),
                etat.envoyesJour(), null, null, (long) etat.envoyesMois(),
                "ce mois-ci" + (etat.quotaMois() > 0 ? " sur " + etat.quotaMois() : ""), "/admin"));
    }

    private Action ecarts() {
        long[] l = jdbc.sql("""
                select count(*) as n, coalesce(sum(ecart_encaissement), 0) as somme
                  from commande where ecart_encaissement > 0 and ecart_regularise_le is null
                """).query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("somme")}).single();
        return new Action("ECARTS", "Écarts à régulariser", l[0], l[0] == 0 ? null : l[1], null, null, null, "/admin/ecarts");
    }

    private Action remboursementsEnLigne(Instant maintenant) {
        long[] l = jdbc.sql("""
                select count(*) as n, coalesce(sum(coalesce(montant_a_rembourser, montant)), 0) as somme, min(date_creation) as plus_ancien
                  from paiement where statut = 'A_REMBOURSER'
                """).query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("somme"), jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("REMBOURSEMENTS_EN_LIGNE", "Remboursements en ligne à faire", l[0], l[0] == 0 ? null : l[1],
                l[0] == 0 ? null : l[2], null, null, "/admin/paiements");
    }

    private Action remboursementsEnMainPropre(Instant maintenant) {
        long[] l = jdbc.sql("""
                select count(*) as n, coalesce(sum(montant), 0) as somme, min(date_creation) as plus_ancien
                  from remise_client where statut = 'A_REMETTRE'
                """).query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("somme"), jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("REMBOURSEMENTS_EN_MAIN_PROPRE", "Remboursements en main propre à remettre", l[0], l[0] == 0 ? null : l[1],
                l[0] == 0 ? null : l[2], null, null, "/admin/remises");
    }

    /**
     * Conversions publicitaires qui ne partent pas : en échec, en attente depuis plus que le délai d'alerte, ou
     * abandonnées après essai depuis moins de 7 jours.
     */
    private Action conversionsEnEchec(Instant maintenant) {
        long[] l = jdbc.sql("""
                select count(*) as n, count(*) filter (where j.statut = 'ABANDONNEE') as abandonnees,
                       min(j.date_creation) as plus_ancien
                  from journal_conversion j, parametres_site p
                 where p.id = 1
                   and (j.statut = 'ECHOUEE'
                        or (j.statut = 'EN_ATTENTE' and j.date_creation <= :maintenant - make_interval(hours => p.delai_alerte_conversions_heures))
                        or (j.statut = 'ABANDONNEE' and j.nombre_tentatives > 0 and j.date_creation > :maintenant - interval '7 days'))
                """)
                .param("maintenant", java.time.OffsetDateTime.ofInstant(maintenant, ZoneOffset.UTC))
                .query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("abandonnees"), jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("CONVERSIONS_EN_ECHEC", "Conversions publicitaires en échec", l[0], null,
                l[0] == 0 || l[2] < 0 ? null : l[2], l[1], "abandonnée(s)", "/admin/conversions");
    }

    private Action sav(Instant maintenant) {
        long[] l = jdbc.sql("""
                select count(*) as n, count(*) filter (where statut = 'OUVERTE') as sans_reponse, min(date_creation) as plus_ancien
                  from demande_sav where statut not in ('RESOLUE', 'REFUSEE')
                """).query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("sans_reponse"), jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("SAV_OUVERTES", "Demandes après-vente ouvertes", l[0], null, l[0] == 0 ? null : l[2], l[1],
                "sans première réponse", "/admin/sav");
    }

    /** Clients dont un message important n'est pas parti par e-mail (quota, panne) : l'équipe les appelle. */
    private Action messagesAAppeler(Instant maintenant) {
        long[] l = jdbc.sql("select count(*) as n, min(cree_le) as plus_ancien from message_a_appeler where traite_le is null")
                .query((rs, i) -> new long[] {rs.getLong("n"), jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("MESSAGES_A_APPELER", "Clients à appeler (e-mail non parti)", l[0], null, ancienneteOuNull(l), null, null,
                "/admin/messages-a-appeler");
    }

    private Action avis(Instant maintenant) {
        long[] l = jdbc.sql("select count(*) as n, min(date_creation) as plus_ancien from avis where statut = 'EN_ATTENTE'")
                .query((rs, i) -> new long[] {rs.getLong("n"), jours(rs.getTimestamp("plus_ancien"), maintenant)}).single();
        return new Action("AVIS_EN_ATTENTE", "Avis à modérer", l[0], null, ancienneteOuNull(l), null, null, "/admin/avis");
    }

    /** Un pack en vente qui ne coûte pas moins que ses éléments séparés : l'économie n'est plus affichée. */
    private Optional<Action> packsSansEconomie() {
        long nombre = packDepot.findByActifTrueOrderByNomAsc().stream()
                .map(p -> EtatPack.de(p, horloge.instant()))
                .filter(e -> e.visible() && e.economie() <= 0)
                .count();
        return nombre == 0 ? Optional.empty() : Optional.of(new Action("PACKS_SANS_ECONOMIE",
                "Packs en vente sans économie pour le client", nombre, null, null, null, null, "/admin/packs"));
    }

    private List<Action> stocks() {
        long[] l = jdbc.sql("""
                select count(*) filter (where v.stock = 0) as ruptures,
                       count(*) filter (where v.stock > 0 and v.stock <= v.seuil_alerte) as faibles
                  from variante_produit v join produit p on p.id = v.produit_id
                 where p.date_retrait is null and v.actif
                """).query((rs, i) -> new long[] {rs.getLong("ruptures"), rs.getLong("faibles")}).single();
        return List.of(
                new Action("STOCK_RUPTURES", "Variantes en rupture de stock", l[0], null, null, null, null, "/admin/stock?filtre=rupture"),
                new Action("STOCK_FAIBLE", "Variantes à stock faible", l[1], null, null, null, null, "/admin/stock?filtre=faible"));
    }

    private static long jours(java.sql.Timestamp date, Instant maintenant) {
        return date == null ? -1 : Math.max(0, Duration.between(date.toInstant(), maintenant).toDays());
    }

    private static Long ancienneteOuNull(long[] l) {
        return l[0] == 0 || l[1] < 0 ? null : l[1];
    }

    // ------------------------------------------------------------------------------------------------ chiffres

    /** {@code du} et {@code au} inclus ; absents : les 30 derniers jours, aujourd'hui compris. */
    @Transactional(readOnly = true)
    public Chiffres chiffres(LocalDate du, LocalDate au) {
        LocalDate aujourdhui = horloge.instant().atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate fin = au == null ? aujourdhui : au;
        LocalDate debut = du == null ? fin.minusDays(29) : du;
        if (debut.isAfter(fin)) {
            throw new ParametreInvalideException("du", "La date de début doit précéder la date de fin.");
        }
        if (jours(debut, fin) > JOURS_MAX) {
            throw new ParametreInvalideException("du", "La période est limitée à un an.");
        }
        Instant de = debut.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant jusqua = fin.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        Commandes commandes = commandes(de, jusqua);
        Encaissements encaissements = encaissements(de, jusqua);
        return new Chiffres(debut, fin, commandes, encaissements, meilleuresVentes(de, jusqua), sources(de, jusqua),
                annulationsLivraison(de, jusqua), paniers(de, jusqua, commandes.passees()), serie(debut, fin, de, jusqua),
                ventesPacks(de, jusqua));
    }

    private static long jours(LocalDate debut, LocalDate fin) {
        return Duration.between(debut.atStartOfDay(), fin.plusDays(1).atStartOfDay()).toDays();
    }

    private Commandes commandes(Instant de, Instant jusqua) {
        long[] l = jdbc.sql("""
                select count(*) filter (where %s) as passees,
                       count(*) filter (where %s and c.statut = 'ANNULEE') as annulees,
                       count(*) filter (where %s) as retenues,
                       coalesce(sum(c.total) filter (where %s), 0) as valeur
                  from commande c where c.date_creation >= :de and c.date_creation < :jusqua
                """.formatted(PASSEE, PASSEE, RETENUE, RETENUE)).param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua))
                .query((rs, i) -> new long[] {rs.getLong("passees"), rs.getLong("annulees"), rs.getLong("retenues"), rs.getLong("valeur")}).single();
        long moyen = l[2] == 0 ? 0 : Math.round((double) l[3] / l[2]);
        return new Commandes(l[0], l[1], l[2], l[3], moyen);
    }

    private Encaissements encaissements(Instant de, Instant jusqua) {
        long livraison = somme("select coalesce(sum(montant), 0) from encaissement where date_encaissement >= :de and date_encaissement < :jusqua", de, jusqua);
        long enLigne = somme("select coalesce(sum(montant), 0) from paiement where statut in ('REUSSI', 'A_REMBOURSER', 'REMBOURSE') and date_confirmation >= :de and date_confirmation < :jusqua", de, jusqua);
        long avoirs = somme("select coalesce(sum(total_ttc), 0) from avoir where date_emission >= :de and date_emission < :jusqua", de, jusqua);
        return new Encaissements(livraison, enLigne, avoirs, livraison + enLigne - avoirs);
    }

    private long somme(String sql, Instant de, Instant jusqua) {
        return jdbc.sql(sql).param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua)).query(Long.class).single();
    }

    private List<VenteProduit> meilleuresVentes(Instant de, Instant jusqua) {
        return jdbc.sql("""
                -- type-ligne: produit (le classement porte sur les produits, pas sur les prestations)
                -- packs: composants (unités et montant ventilé)
                select l.sku, max(l.nom_produit) as nom, sum(l.quantite) as quantite, sum(l.total_ligne) as ca
                  from ligne_commande l join commande c on c.id = l.commande_id
                 where l.type = 'PRODUIT' and %s and c.date_creation >= :de and c.date_creation < :jusqua
                 group by l.sku order by ca desc, quantite desc, l.sku limit %d
                """.formatted(RETENUE, MEILLEURES_VENTES)).param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua))
                .query((rs, i) -> new VenteProduit(rs.getString("sku"), rs.getString("nom"), rs.getLong("quantite"), rs.getLong("ca"))).list();
    }

    private List<VentePack> ventesPacks(Instant de, Instant jusqua) {
        return jdbc.sql("""
                select k.sku, max(k.nom) as nom, sum(k.quantite) as quantite, sum(k.total) as ca
                  from pack_commande k join commande c on c.id = k.commande_id
                 where %s and c.date_creation >= :de and c.date_creation < :jusqua
                 group by k.sku order by ca desc, quantite desc, k.sku limit %d
                """.formatted(RETENUE, MEILLEURES_VENTES)).param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua))
                .query((rs, i) -> new VentePack(rs.getString("sku"), rs.getString("nom"), rs.getLong("quantite"), rs.getLong("ca"))).list();
    }

    private List<VenteSource> sources(Instant de, Instant jusqua) {
        // « [.] » plutôt qu'un point échappé : aucune barre oblique inverse à écrire dans le SQL
        List<VenteSource> toutes = jdbc.sql("""
                select coalesce(
                         nullif(lower(btrim(c.utm_source)), ''),
                         case when coalesce(c.gclid, c.gbraid, c.wbraid) <> '' then 'google'
                              when c.fbclid is not null and c.fbclid <> '' then 'facebook' end,
                         nullif(nullif(lower(regexp_replace(substring(c.referent from '^https?://([^/:?#]+)'), '^www[.]', '')), :hote), ''),
                         :direct) as source,
                       count(*) as commandes, coalesce(sum(c.total), 0) as ca
                  from commande c
                 where %s and c.date_creation >= :de and c.date_creation < :jusqua
                 group by 1 order by ca desc, commandes desc, 1
                """.formatted(RETENUE)).param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua)).param("hote", hote(proprietesBoutique.urlSite()))
                .param("direct", DIRECT_OU_INCONNU)
                .query((rs, i) -> new VenteSource(rs.getString("source"), rs.getLong("commandes"), rs.getLong("ca"),
                        DIRECT_OU_INCONNU.equals(rs.getString("source")))).list();
        if (toutes.size() <= SOURCES_AFFICHEES) {
            return toutes;
        }
        List<VenteSource> affichees = new ArrayList<>(toutes.subList(0, SOURCES_AFFICHEES));
        long commandes = 0;
        long ca = 0;
        for (VenteSource s : toutes.subList(SOURCES_AFFICHEES, toutes.size())) {
            commandes += s.commandes();
            ca += s.chiffreAffaires();
        }
        affichees.add(new VenteSource("autres sources", commandes, ca, false));
        return affichees;
    }

    static String hote(String url) {
        try {
            String h = URI.create(url).getHost();
            return h == null ? "" : h.toLowerCase().replaceFirst("^www[.]", "");
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private AnnulationsLivraison annulationsLivraison(Instant de, Instant jusqua) {
        long[] l = jdbc.sql("""
                select count(*) as n, count(*) filter (where c.statut = 'ANNULEE') as annulees
                  from commande c
                 where c.mode_paiement = 'A_LA_LIVRAISON' and %s and c.date_creation >= :de and c.date_creation < :jusqua
                """.formatted(PASSEE)).param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua))
                .query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("annulees")}).single();
        Map<String, Long> comptes = new LinkedHashMap<>();
        jdbc.sql("""
                select coalesce(c.motif_annulation, :sans) as motif, count(*) as n
                  from commande c
                 where c.mode_paiement = 'A_LA_LIVRAISON' and c.statut = 'ANNULEE' and c.date_creation >= :de and c.date_creation < :jusqua
                 group by 1
                """).param("sans", SANS_MOTIF).param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua))
                .query((rs, i) -> comptes.put(rs.getString("motif"), rs.getLong("n"))).list();
        List<MotifCompte> parMotif = new ArrayList<>();
        for (MotifAnnulation m : MotifAnnulation.values()) {
            long n = comptes.getOrDefault(m.name(), 0L);
            if (n > 0) {
                parMotif.add(new MotifCompte(m.name(), m.libelle(), n));
            }
        }
        long sansMotif = comptes.getOrDefault(SANS_MOTIF, 0L);
        if (sansMotif > 0) {
            parMotif.add(new MotifCompte(SANS_MOTIF, "Motif non renseigné", sansMotif));
        }
        parMotif.sort((a, b) -> Long.compare(b.nombre(), a.nombre()));
        return new AnnulationsLivraison(l[0], l[1], pointsDeBase(l[1], l[0]), parMotif);
    }

    private Paniers paniers(Instant de, Instant jusqua, long commandesPassees) {
        long actifs = jdbc.sql("select count(*) from panier where date_modification >= :de and date_modification < :jusqua")
                .param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua)).query(Long.class).single();
        // Une commande suppose un panier : le dénominateur n'est jamais inférieur au nombre de commandes
        long base = Math.max(actifs, commandesPassees);
        return new Paniers(base, commandesPassees, pointsDeBase(commandesPassees, base));
    }

    static int pointsDeBase(long partie, long total) {
        return total <= 0 ? 0 : (int) Math.round(10_000.0 * partie / total);
    }

    private Serie serie(LocalDate debut, LocalDate fin, Instant de, Instant jusqua) {
        boolean semaines = jours(debut, fin) > JOURS_PAR_SEMAINE;
        Map<LocalDate, long[]> parJour = new TreeMap<>();
        for (LocalDate j = debut; !j.isAfter(fin); j = j.plusDays(1)) {
            parJour.put(j, new long[2]);
        }
        cumuler(parJour, "select (c.date_creation at time zone 'UTC')::date as jour, count(*) as n from commande c where " + PASSEE
                + " and c.date_creation >= :de and c.date_creation < :jusqua group by 1", de, jusqua, 0, 1);
        cumuler(parJour, "select (date_encaissement at time zone 'UTC')::date as jour, sum(montant) as n from encaissement "
                + "where date_encaissement >= :de and date_encaissement < :jusqua group by 1", de, jusqua, 1, 1);
        cumuler(parJour, "select (date_confirmation at time zone 'UTC')::date as jour, sum(montant) as n from paiement "
                + "where statut in ('REUSSI', 'A_REMBOURSER', 'REMBOURSE') "
                + "and date_confirmation >= :de and date_confirmation < :jusqua group by 1", de, jusqua, 1, 1);
        cumuler(parJour, "select (date_emission at time zone 'UTC')::date as jour, sum(total_ttc) as n from avoir "
                + "where date_emission >= :de and date_emission < :jusqua group by 1", de, jusqua, 1, -1);

        Map<LocalDate, long[]> regroupe = new TreeMap<>();
        parJour.forEach((jour, v) -> {
            LocalDate cle = semaines ? jour.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : jour;
            long[] total = regroupe.computeIfAbsent(cle, k -> new long[2]);
            total[0] += v[0];
            total[1] += v[1];
        });
        List<PointSerie> points = new ArrayList<>();
        regroupe.forEach((cle, v) -> points.add(new PointSerie(cle, v[0], v[1])));
        return new Serie(semaines ? "SEMAINE" : "JOUR", points);
    }

    /** Ajoute (ou retranche, selon {@code signe}) les valeurs d'une requête « jour, n » dans la colonne {@code colonne}. */
    private void cumuler(Map<LocalDate, long[]> parJour, String sql, Instant de, Instant jusqua, int colonne, int signe) {
        jdbc.sql(sql).param("de", java.sql.Timestamp.from(de)).param("jusqua", java.sql.Timestamp.from(jusqua)).query((rs, i) -> {
            long[] v = parJour.get(rs.getObject("jour", LocalDate.class));
            if (v != null) {
                v[colonne] += signe * rs.getLong("n");
            }
            return null;
        }).list();
    }
}
