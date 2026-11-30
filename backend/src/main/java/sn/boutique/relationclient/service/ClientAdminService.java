package sn.boutique.relationclient.service;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.apresvente.modele.MotifSav;
import sn.boutique.apresvente.modele.StatutSav;
import sn.boutique.catalogue.dto.PageReponse;
import sn.boutique.noyau.csv.CelluleCsv;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.relationclient.dto.RelationClient.AvisClient;
import sn.boutique.relationclient.dto.RelationClient.ClientFiche;
import sn.boutique.relationclient.dto.RelationClient.ClientLigne;
import sn.boutique.relationclient.dto.RelationClient.CommandeClient;
import sn.boutique.relationclient.dto.RelationClient.DecisionConsentement;
import sn.boutique.relationclient.dto.RelationClient.SavClient;

/**
 * Clients dans le back-office (6f-3) : liste, recherche, fiche (commandes, avis, SAV, consentement, blocage du paiement à la
 * livraison) et export CSV. <strong>Lecture seule</strong> : l'équipe ne modifie jamais les données personnelles d'un client
 * (c'est le client qui les gère, ou qui demande leur correction). Les commandes comptées sont celles qui ne sont pas annulées.
 */
@Service
@RequiredArgsConstructor
public class ClientAdminService {

    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final int EXPORT_MAX = 50_000;
    private static final int FICHE_MAX = 100;

    public record Export(byte[] octets, int lignes) {
    }

    private final JdbcClient jdbc;
    private final TelephoneBloqueService blocages;

    @Transactional(readOnly = true)
    public PageReponse<ClientLigne> lister(String q, int page, int taille) {
        String recherche = q == null ? "" : q.strip();
        String motif = "%" + recherche.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String chiffres = "%" + recherche.replaceAll("[^0-9]", "") + "%";
        boolean filtre = !recherche.isEmpty();
        boolean cherchePhone = recherche.replaceAll("[^0-9]", "").length() >= 3;
        String condition = !filtre ? "" : """
                 and (unaccent(lower(concat_ws(' ', u.prenom, u.nom, u.email))) like unaccent(:motif) escape '\\'
                      or (:cherchePhone and regexp_replace(coalesce(u.telephone, ''), '[^0-9]', '', 'g') like :chiffres))
                """;
        long total = requete("select count(*) from utilisateur u where u.role = 'CLIENT'" + condition, filtre, motif, chiffres, cherchePhone)
                .query(Long.class).single();
        List<ClientLigne> lignes = requete(SELECT_LIGNE + " where u.role = 'CLIENT'" + condition
                        + " order by u.date_creation desc, u.id desc limit :taille offset :decalage", filtre, motif, chiffres, cherchePhone)
                .param("taille", taille).param("decalage", (long) (page - 1) * taille)
                .query((rs, i) -> ligne(rs)).list();
        return PageReponse.de(lignes, page, taille, total);
    }

    private JdbcClient.StatementSpec requete(String sql, boolean filtre, String motif, String chiffres, boolean cherchePhone) {
        JdbcClient.StatementSpec spec = jdbc.sql(sql);
        if (filtre) {
            spec = spec.param("motif", motif).param("chiffres", chiffres).param("cherchePhone", cherchePhone);
        }
        return spec;
    }

    private static final String SELECT_LIGNE = """
            select u.id, u.prenom, u.nom, u.email, u.telephone, u.date_creation, u.actif, u.consentement_marketing,
                   (select count(*) from commande c where c.utilisateur_id = u.id and c.statut <> 'ANNULEE') as nb_commandes,
                   (select coalesce(sum(c.total), 0) from commande c where c.utilisateur_id = u.id and c.statut <> 'ANNULEE') as total_commandes,
                   exists (select 1 from telephone_bloque b where b.telephone = u.telephone and not b.leve) as bloque
              from utilisateur u
            """;

    private static ClientLigne ligne(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ClientLigne(rs.getLong("id"), rs.getString("prenom"), rs.getString("nom"), rs.getString("email"),
                rs.getString("telephone"), rs.getTimestamp("date_creation").toInstant(), rs.getBoolean("actif"),
                rs.getLong("nb_commandes"), rs.getLong("total_commandes"), rs.getBoolean("consentement_marketing"),
                rs.getBoolean("bloque"));
    }

    @Transactional(readOnly = true)
    public ClientFiche fiche(Long id) {
        ClientLigne c = jdbc.sql(SELECT_LIGNE + " where u.id = :id and u.role = 'CLIENT'").param("id", id)
                .query((rs, i) -> ligne(rs)).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Client", String.valueOf(id)));
        var identite = jdbc.sql("select email_verifie, date_consentement, source_consentement from utilisateur where id = :id")
                .param("id", id).query((rs, i) -> new Object[] {rs.getBoolean(1), rs.getTimestamp(2), rs.getString(3)}).single();
        var consentements = jdbc.sql("select consentement, source, date_decision from historique_consentement "
                        + "where utilisateur_id = :id order by date_decision desc, id desc limit 50").param("id", id)
                .query((rs, i) -> new DecisionConsentement(rs.getBoolean(1), rs.getString(2), rs.getTimestamp(3).toInstant())).list();
        var commandes = jdbc.sql("select numero, statut, total, mode_paiement, date_creation from commande where utilisateur_id = :id "
                        + "order by date_creation desc, id desc limit " + FICHE_MAX).param("id", id)
                .query((rs, i) -> new CommandeClient(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant())).list();
        var avis = jdbc.sql("select a.id, p.nom, a.note, a.statut, a.date_creation from avis a join produit p on p.id = a.produit_id "
                        + "where a.utilisateur_id = :id order by a.date_creation desc, a.id desc limit " + FICHE_MAX).param("id", id)
                .query((rs, i) -> new AvisClient(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant())).list();
        var sav = jdbc.sql("select s.id, c.numero, s.motif, s.statut, s.date_creation from demande_sav s join commande c on c.id = s.commande_id "
                        + "where c.utilisateur_id = :id order by s.date_creation desc, s.id desc limit " + FICHE_MAX).param("id", id)
                .query((rs, i) -> new SavClient(rs.getLong(1), rs.getString(2), MotifSav.valueOf(rs.getString(3)),
                        StatutSav.valueOf(rs.getString(4)), rs.getTimestamp(5).toInstant())).list();
        boolean telephone = c.telephone() != null;
        return new ClientFiche(c.id(), c.prenom(), c.nom(), c.email(), (Boolean) identite[0], c.telephone(), c.dateInscription(),
                c.actif(), c.consentementMarketing(), identite[1] == null ? null : ((java.sql.Timestamp) identite[1]).toInstant(),
                (String) identite[2], consentements, c.nombreCommandes(), c.totalCommandes(), commandes, avis, sav,
                telephone ? blocages.actif(c.telephone()).orElse(null) : null,
                telephone ? blocages.historique(c.telephone()) : List.of());
    }

    /** CSV (séparateur « ; », UTF-8 avec BOM pour Excel) de tous les clients : données personnelles, export à journaliser. */
    @Transactional(readOnly = true)
    public Export exporter() {
        List<ClientLigne> clients = jdbc.sql(SELECT_LIGNE + " where u.role = 'CLIENT' order by u.id limit " + EXPORT_MAX)
                .query((rs, i) -> ligne(rs)).list();
        StringBuilder csv = new StringBuilder(
                "Identifiant;Prénom;Nom;E-mail;Téléphone;Inscription;Compte actif;Accepte le marketing;Commandes;Total commandes (FCFA)\r\n");
        for (ClientLigne c : clients) {
            csv.append(String.join(";", String.valueOf(c.id()), CelluleCsv.securisee(c.prenom()), CelluleCsv.securisee(c.nom()),
                            CelluleCsv.securisee(c.email()), CelluleCsv.securisee(c.telephone()),
                            c.dateInscription().atOffset(ZoneOffset.UTC).toLocalDate().toString(), c.actif() ? "oui" : "non",
                            c.consentementMarketing() ? "oui" : "non", String.valueOf(c.nombreCommandes()),
                            String.valueOf(c.totalCommandes())))
                    .append("\r\n");
        }
        byte[] texte = csv.toString().getBytes(StandardCharsets.UTF_8);
        byte[] octets = new byte[BOM.length + texte.length];
        System.arraycopy(BOM, 0, octets, 0, BOM.length);
        System.arraycopy(texte, 0, octets, BOM.length, texte.length);
        return new Export(octets, clients.size());
    }
}
