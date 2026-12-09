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
 * Argent encaissé sur place par les techniciens et pas encore remis. Une remise solde tout ce qui est en attente chez un
 * technicien : montant remis saisi, écart calculé (positif = il manque de l'argent), motif obligatoire s'il y en a un.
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

    public record Vue(long totalNonRemis, List<Caisse> caisses, List<Remise> remises) {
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
                         where e.remise_id is null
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
        return new Vue(caisses.stream().mapToLong(Caisse::attendu).sum(), caisses, remises);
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
                        select id, montant from encaissement_technicien where technicien_id = :t and remise_id is null for update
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
}
