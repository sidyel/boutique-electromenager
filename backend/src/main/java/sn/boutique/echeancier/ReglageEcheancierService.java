package sn.boutique.echeancier;

import java.util.Map;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.noyau.erreur.ConflitException;

/** Réglages du paiement en plusieurs fois : activation de chaque mode, seuils, nombre et rythme des versements. */
@Service
@RequiredArgsConstructor
public class ReglageEcheancierService {

    public record Reglages(boolean acompteActif, boolean echelonneActif, boolean creditPrevu,
                           @Min(1) @Max(99) int acomptePourcent,
                           @Min(1) @Max(1_000_000_000) long acompteObligatoireDes,
                           @Min(1) @Max(1_000_000_000) long echelonneDes,
                           @Min(2) @Max(4) int echeancesMax,
                           @Min(1) @Max(60) int intervalleJours,
                           @Min(1) @Max(180) int delaiMaxJours,
                           @Min(0) @Max(30) int joursDeGrace,
                           @Min(0) @Max(15) int rappelJoursAvant,
                           @Min(0) @Max(1_000_000) long fraisDossier,
                           long version) {
    }

    private final JdbcClient jdbc;
    private final JournalAdministration journal;

    @Transactional(readOnly = true)
    public Reglages lire() {
        return jdbc.sql("""
                        select acompte_actif, echelonne_actif, credit_prevu, acompte_pourcent, acompte_obligatoire_des,
                               echelonne_des, echeances_max, intervalle_jours, delai_max_jours, jours_de_grace,
                               rappel_jours_avant, frais_dossier, version
                          from reglage_echeancier where id = 1
                        """)
                .query((rs, i) -> new Reglages(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3), rs.getInt(4),
                        rs.getLong(5), rs.getLong(6), rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getInt(10),
                        rs.getInt(11), rs.getLong(12), rs.getLong(13)))
                .single();
    }

    @Transactional
    public Reglages modifier(Reglages r) {
        Reglages avant = lire();
        int lignes = jdbc.sql("""
                        update reglage_echeancier set acompte_actif = :aa, echelonne_actif = :ea, credit_prevu = :cp,
                               acompte_pourcent = :ap, acompte_obligatoire_des = :ao, echelonne_des = :ed,
                               echeances_max = :em, intervalle_jours = :ij, delai_max_jours = :dm, jours_de_grace = :jg,
                               rappel_jours_avant = :ra, frais_dossier = :fd, version = version + 1
                         where id = 1 and version = :version
                        """)
                .param("aa", r.acompteActif()).param("ea", r.echelonneActif()).param("cp", r.creditPrevu())
                .param("ap", r.acomptePourcent()).param("ao", r.acompteObligatoireDes()).param("ed", r.echelonneDes())
                .param("em", r.echeancesMax()).param("ij", r.intervalleJours()).param("dm", r.delaiMaxJours())
                .param("jg", r.joursDeGrace()).param("ra", r.rappelJoursAvant()).param("fd", r.fraisDossier())
                .param("version", r.version()).update();
        if (lignes == 0) {
            throw new ConflitException("VERSION_PERIMEE", "Ces réglages ont changé entre-temps : rechargez la page.");
        }
        journal.enregistrer("REGLAGES_ECHEANCIER", "ReglageEcheancier", 1,
                Map.of("acompteActif", avant.acompteActif(), "echelonneActif", avant.echelonneActif(),
                        "acomptePourcent", avant.acomptePourcent(), "fraisDossier", avant.fraisDossier()),
                Map.of("acompteActif", r.acompteActif(), "echelonneActif", r.echelonneActif(),
                        "acomptePourcent", r.acomptePourcent(), "fraisDossier", r.fraisDossier()));
        return lire();
    }
}
