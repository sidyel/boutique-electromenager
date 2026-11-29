package sn.boutique.commande.facture;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Argent à remettre au client en main propre : commande payée à la livraison dont un retour (ou un avoir de régularisation
 * qui dépasse l'écart) crédite plus que ce qui restait dû. Une ligne « à remettre » est créée avec le retour ; elle est
 * « marquée remise » avec le montant, la personne, la date et le moyen (espèces ou mobile money).
 * <p>
 * Le montant remis doit être égal au montant dû : pas de remise partielle (à revoir si le besoin apparaît).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RemiseClientService {

    /** Tolérance sur la date saisie : une remise ne peut pas dater du futur (à quelques minutes d'horloge près). */
    private static final Duration TOLERANCE_FUTUR = Duration.ofMinutes(5);

    public enum Etat { A_REMETTRE, REMIS }

    public enum Moyen { ESPECES, WAVE, ORANGE_MONEY, AUTRE }

    public record Remise(long id, String numeroCommande, String nomClient, String avoir, long montant, String statut,
                         Instant dateCreation, Long montantRemis, String moyen, String moyenPrecision, String remisPar,
                         Instant dateRemise) {
    }

    public record RemiseFaiteRequete(
            @NotNull(message = "Le montant remis est obligatoire") Long montant,
            @NotNull(message = "Le moyen est obligatoire") Moyen moyen,
            @Size(max = 200) String moyenPrecision,
            @NotNull(message = "Indiquez qui a remis l'argent") @Size(min = 1, max = 120) String remisPar,
            Instant remisLe) {
    }

    private final JdbcClient jdbc;
    private final Clock horloge;

    /** À appeler dans la transaction du retour. */
    void creer(long commandeId, String numeroAvoir, long montant) {
        jdbc.sql("""
                        insert into remise_client (commande_id, avoir_numero, montant, date_creation)
                        values (:commande, :avoir, :montant, :date)
                        """)
                .param("commande", commandeId).param("avoir", numeroAvoir).param("montant", montant)
                .param("date", java.sql.Timestamp.from(horloge.instant())).update();
    }

    @Transactional(readOnly = true)
    public List<Remise> lister(Etat etat) {
        return jdbc.sql("""
                        select r.id, c.numero, c.nom_client, r.avoir_numero, r.montant, r.statut, r.date_creation,
                               r.montant_remis, r.moyen, r.moyen_precision, r.remis_par, r.date_remise
                          from remise_client r join commande c on c.id = r.commande_id
                         where r.statut = :statut
                         order by case when r.statut = 'REMIS' then r.date_remise end desc nulls last, r.id
                         limit 200
                        """)
                .param("statut", etat.name())
                .query((rs, i) -> new Remise(rs.getLong("id"), rs.getString("numero"), rs.getString("nom_client"),
                        rs.getString("avoir_numero"), rs.getLong("montant"), rs.getString("statut"),
                        rs.getTimestamp("date_creation").toInstant(), (Long) rs.getObject("montant_remis"),
                        rs.getString("moyen"), rs.getString("moyen_precision"), rs.getString("remis_par"),
                        rs.getTimestamp("date_remise") == null ? null : rs.getTimestamp("date_remise").toInstant()))
                .list();
    }

    @Transactional
    public Remise marquerRemise(long id, Long auteurId, RemiseFaiteRequete requete) {
        Remise remise = jdbc.sql("select id from remise_client where id = :id for update").param("id", id)
                .query(Long.class).optional()
                .map(trouve -> lire(id)).orElseThrow(() -> new RessourceIntrouvableException("Remise", id));
        if (!"A_REMETTRE".equals(remise.statut())) {
            throw new ConflitException("DEJA_REMISE", "Cet argent a déjà été remis au client.");
        }
        if (requete.montant() != remise.montant()) {
            throw new RegleMetierException("MONTANT_DIFFERENT",
                    "Le montant remis (%d FCFA) doit être égal au montant dû (%d FCFA).".formatted(requete.montant(),
                            remise.montant()));
        }
        String precision = requete.moyenPrecision() == null || requete.moyenPrecision().isBlank() ? null
                : requete.moyenPrecision().strip();
        if (requete.moyen() == Moyen.AUTRE && precision == null) {
            throw new RegleMetierException("MOYEN_A_PRECISER", "Précisez le moyen « autre ».");
        }
        String par = requete.remisPar().strip();
        if (par.isEmpty()) {
            throw new RegleMetierException("REMIS_PAR_REQUIS", "Indiquez qui a remis l'argent.");
        }
        Instant maintenant = horloge.instant();
        Instant quand = requete.remisLe() == null ? maintenant : requete.remisLe();
        if (quand.isAfter(maintenant.plus(TOLERANCE_FUTUR))) {
            throw new RegleMetierException("DATE_FUTURE", "La date de remise ne peut pas être dans le futur.");
        }
        jdbc.sql("""
                        update remise_client set statut = 'REMIS', montant_remis = :montant, moyen = :moyen,
                               moyen_precision = :precision, remis_par = :par, date_remise = :quand, marque_par_id = :auteur
                         where id = :id
                        """)
                .param("montant", requete.montant()).param("moyen", requete.moyen().name())
                .param("precision", precision).param("par", par).param("quand", java.sql.Timestamp.from(quand))
                .param("auteur", auteurId).param("id", id).update();
        log.info("Remise au client {} marquée faite ({} FCFA)", id, requete.montant());
        return lire(id);
    }

    private Remise lire(long id) {
        return jdbc.sql("""
                        select r.id, c.numero, c.nom_client, r.avoir_numero, r.montant, r.statut, r.date_creation,
                               r.montant_remis, r.moyen, r.moyen_precision, r.remis_par, r.date_remise
                          from remise_client r join commande c on c.id = r.commande_id where r.id = :id
                        """).param("id", id)
                .query((rs, i) -> new Remise(rs.getLong("id"), rs.getString("numero"), rs.getString("nom_client"),
                        rs.getString("avoir_numero"), rs.getLong("montant"), rs.getString("statut"),
                        rs.getTimestamp("date_creation").toInstant(), (Long) rs.getObject("montant_remis"),
                        rs.getString("moyen"), rs.getString("moyen_precision"), rs.getString("remis_par"),
                        rs.getTimestamp("date_remise") == null ? null : rs.getTimestamp("date_remise").toInstant()))
                .single();
    }
}
