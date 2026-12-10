package sn.boutique.installation.service;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Argent encaissé sur place par les techniciens. Seules les <strong>espèces</strong> sont dans leur caisse : une remise
 * solde tout ce qui est en attente chez un technicien (montant remis saisi, écart calculé, positif = il manque, motif
 * obligatoire). Un paiement Wave ou Orange Money déclaré reste « à vérifier » jusqu'à son rapprochement avec le compte
 * marchand.
 */
@Service
@RequiredArgsConstructor
public class CaisseService {

    public record Encaissement(String numero, String nature, long montant, String moyen, Instant date) {
    }

    public record Caisse(long technicienId, String technicien, long attendu, List<Encaissement> encaissements) {
    }

    public record Remise(long id, String technicien, long montantAttendu, long montantRemis, long ecart, String motif,
                         String recuPar, Instant date) {
    }

    public record AVerifier(long id, String technicien, String numero, String nature, long montant, String moyen,
                            Instant date) {
    }

    public record Vue(long totalNonRemis, List<Caisse> caisses, List<Remise> remises, List<AVerifier> aVerifier) {
    }

    private final JdbcClient jdbc;
    private final JournalAdministration journal;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public Vue vue() {
        record Ligne(long technicienId, String technicien, Encaissement encaissement) {
        }
        List<Ligne> lignes = jdbc.sql("""
                        select e.technicien_id, trim(u.prenom || ' ' || u.nom), c.numero, e.nature, e.montant, e.moyen,
                               e.date_encaissement
                          from encaissement_technicien e
                          join utilisateur u on u.id = e.technicien_id
                          join commande c on c.id = e.commande_id
                         where e.remise_id is null and e.moyen = 'ESPECES'
                         order by 2, e.date_encaissement
                        """)
                .query((rs, i) -> new Ligne(rs.getLong(1), rs.getString(2), new Encaissement(rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getString(6), rs.getObject(7, OffsetDateTime.class).toInstant())))
                .list();
        Map<Long, List<Ligne>> parTechnicien = new LinkedHashMap<>();
        lignes.forEach(l -> parTechnicien.computeIfAbsent(l.technicienId(), i -> new java.util.ArrayList<>()).add(l));
        List<Caisse> caisses = parTechnicien.values().stream()
                .map(l -> new Caisse(l.getFirst().technicienId(), l.getFirst().technicien(),
                        l.stream().mapToLong(x -> x.encaissement().montant()).sum(), l.stream().map(Ligne::encaissement).toList()))
                .toList();
        List<Remise> remises = jdbc.sql("""
                        select r.id, trim(t.prenom || ' ' || t.nom), r.montant_attendu, r.montant_remis, r.ecart, r.motif,
                               trim(a.prenom || ' ' || a.nom), r.date_remise
                          from remise_technicien r
                          join utilisateur t on t.id = r.technicien_id
                          join utilisateur a on a.id = r.recu_par_id
                         order by r.date_remise desc, r.id desc limit 50
                        """)
                .query((rs, i) -> new Remise(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                        rs.getString(6), rs.getString(7), rs.getObject(8, OffsetDateTime.class).toInstant()))
                .list();
        List<AVerifier> aVerifier = jdbc.sql("""
                        select e.id, trim(u.prenom || ' ' || u.nom), c.numero, e.nature, e.montant, e.moyen, e.date_encaissement
                          from encaissement_technicien e
                          join utilisateur u on u.id = e.technicien_id
                          join commande c on c.id = e.commande_id
                         where e.moyen <> 'ESPECES' and e.rapproche_le is null and e.remise_id is null
                         order by e.date_encaissement, e.id
                        """)
                .query((rs, i) -> new AVerifier(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getString(6), rs.getObject(7, OffsetDateTime.class).toInstant()))
                .list();
        return new Vue(caisses.stream().mapToLong(Caisse::attendu).sum(), caisses, remises, aVerifier);
    }

    /**
     * @param montantAttendu total affiché à l'écran : s'il a changé entre-temps, la remise est refusée
     */
    @Transactional
    public void remettre(long technicienId, long recuParId, long montantAttendu, long montantRemis, String motif) {
        // Les lignes en attente sont verrouillées : deux remises simultanées ne soldent pas deux fois
        record EnAttente(long id, long montant) {
        }
        List<EnAttente> attente = jdbc.sql("""
                        select id, montant from encaissement_technicien where technicien_id = :t and remise_id is null and moyen = 'ESPECES' for update
                        """).param("t", technicienId).query((rs, i) -> new EnAttente(rs.getLong(1), rs.getLong(2))).list();
        long attendu = attente.stream().mapToLong(EnAttente::montant).sum();
        if (attendu == 0 || attendu != montantAttendu) {
            throw new ConflitException("CAISSE_MODIFIEE",
                    "La caisse de ce technicien a changé : elle est maintenant de %d FCFA.".formatted(attendu));
        }
        long ecart = attendu - montantRemis;
        String precision = motif == null || motif.isBlank() ? null : motif.strip();
        if (ecart != 0 && precision == null) {
            throw new RegleMetierException("MOTIF_ECART_REQUIS", "Il y a un écart de %d FCFA : indiquez-en le motif.".formatted(ecart));
        }
        long id = jdbc.sql("""
                        insert into remise_technicien (technicien_id, montant_attendu, montant_remis, ecart, motif, recu_par_id,
                            date_remise)
                        values (:t, :a, :r, :e, :m, :p, :d) returning id
                        """)
                .param("t", technicienId).param("a", attendu).param("r", montantRemis).param("e", ecart).param("m", precision)
                .param("p", recuParId).param("d", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC))
                .query(Long.class).single();
        jdbc.sql("update encaissement_technicien set remise_id = :id where id in (:ids)").param("id", id)
                .param("ids", attente.stream().map(EnAttente::id).toList()).update();
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("technicien", technicienId);
        apres.put("attendu", attendu);
        apres.put("remis", montantRemis);
        apres.put("ecart", ecart);
        apres.put("motif", precision);
        journal.enregistrer("CAISSE_TECHNICIEN_REMISE", "RemiseTechnicien", id, null, apres);
    }

    /** Le paiement mobile a été retrouvé sur le compte marchand, sous cette référence. */
    @Transactional
    public void rapprocher(long encaissementId, long parId, String reference) {
        record Paiement(long technicienId, long commandeId, long montant, String moyen) {
        }
        Paiement paiement = jdbc.sql("""
                        update encaissement_technicien set rapproche_le = :d, rapproche_par_id = :p, reference_marchand = :ref
                         where id = :i and moyen <> 'ESPECES' and rapproche_le is null and remise_id is null
                        returning technicien_id, commande_id, montant, moyen
                        """)
                .param("d", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC)).param("p", parId)
                .param("ref", reference.strip()).param("i", encaissementId)
                .query((rs, i) -> new Paiement(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4)))
                .optional()
                .orElseThrow(() -> new ConflitException("PAIEMENT_PAS_A_VERIFIER",
                        "Ce paiement n'est plus à vérifier : rechargez la page."));
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("technicien", paiement.technicienId());
        apres.put("commande", paiement.commandeId());
        apres.put("montant", paiement.montant());
        apres.put("moyen", paiement.moyen());
        apres.put("reference", reference.strip());
        journal.enregistrer("PAIEMENT_TECHNICIEN_RAPPROCHE", "EncaissementTechnicien", encaissementId, null, apres);
    }
}
