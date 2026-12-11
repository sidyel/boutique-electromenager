package sn.boutique.devis;

import java.util.Map;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.noyau.erreur.ConflitException;

/** Réglages des devis : validité, acompte, conditions, et prix de la visite technique (0 = gratuite). */
@Service
@RequiredArgsConstructor
public class ReglageDevisService {

    public record Reglages(@Min(1) @Max(365) int validiteJours, @Min(0) @Max(100) int acomptePourcent,
                           @Min(0) @Max(10_000_000) long visitePrix, boolean visiteDeductible,
                           @NotBlank @Size(max = 2000) String conditions, long version) {
    }

    private final JdbcClient jdbc;
    private final JournalAdministration journal;

    @Transactional(readOnly = true)
    public Reglages lire() {
        return jdbc.sql("""
                        select validite_jours, acompte_pourcent, visite_prix, visite_deductible, conditions, version
                          from reglage_devis where id = 1
                        """)
                .query((rs, i) -> new Reglages(rs.getInt(1), rs.getInt(2), rs.getLong(3), rs.getBoolean(4), rs.getString(5),
                        rs.getLong(6)))
                .single();
    }

    @Transactional
    public Reglages modifier(Reglages r) {
        Reglages avant = lire();
        int lignes = jdbc.sql("""
                        update reglage_devis set validite_jours = :v, acompte_pourcent = :a, visite_prix = :p,
                               visite_deductible = :d, conditions = :c, version = version + 1
                         where id = 1 and version = :version
                        """)
                .param("v", r.validiteJours()).param("a", r.acomptePourcent()).param("p", r.visitePrix())
                .param("d", r.visiteDeductible()).param("c", r.conditions().strip()).param("version", r.version()).update();
        if (lignes == 0) {
            throw new ConflitException("VERSION_PERIMEE", "Ces réglages ont changé entre-temps : rechargez la page.");
        }
        journal.enregistrer("REGLAGES_DEVIS", "ReglageDevis", 1, Map.of("visitePrix", avant.visitePrix(),
                "acomptePourcent", avant.acomptePourcent()), Map.of("visitePrix", r.visitePrix(),
                "acomptePourcent", r.acomptePourcent()));
        return lire();
    }
}
