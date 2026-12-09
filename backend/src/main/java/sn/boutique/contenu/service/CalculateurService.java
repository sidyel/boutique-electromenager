package sn.boutique.contenu.service;

import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.contenu.modele.ReglagesCalculateur;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;

/** Lecture et modification des coefficients du calculateur de puissance (ADR 0015). */
@Service
@RequiredArgsConstructor
public class CalculateurService {

    /** Adresse publique de la page du calculateur (aussi dans le sitemap). */
    public static final String CHEMIN_PUBLIC = "/quelle-puissance-climatiseur";

    private final ParametresSiteDepot depot;
    private final JournalAdministration journal;

    public record ReglagesAdmin(long version, ReglagesCalculateur reglages, ReglagesCalculateur parDefaut,
                                boolean personnalise) {
    }

    @Transactional(readOnly = true)
    public ReglagesCalculateur lire() {
        return effectifs(depot.lire());
    }

    @Transactional(readOnly = true)
    public ReglagesAdmin lirePourAdmin() {
        return admin(depot.lire());
    }

    /** Même mécanique que les autres sections : version lue (409), journal de l'avant et de l'après. */
    @Transactional
    public ReglagesAdmin modifier(long versionLue, ReglagesCalculateur reglages) {
        ParametresSite p = depot.lire();
        if (p.getVersion() != versionLue) {
            throw new ConflitException("MODIFICATION_CONCURRENTE",
                    "Les paramètres ont été modifiés par quelqu'un d'autre. Rechargez la page puis recommencez : rien n'a été écrasé.");
        }
        for (int i = 1; i < reglages.puissances().size(); i++) {
            if (reglages.puissances().get(i).btu() <= reglages.puissances().get(i - 1).btu()) {
                throw new RegleMetierException("PALIERS_NON_CROISSANTS",
                        "Les puissances doivent aller de la plus petite à la plus grande, en BTU.");
            }
        }
        ReglagesCalculateur avant = effectifs(p);
        p.setCalculateurClimatisation(reglages);
        depot.saveAndFlush(p);
        journal.enregistrer("PARAMETRES_CALCULATEUR_MODIFIES", "ParametresSite", "calculateur",
                Map.of("reglages", avant), Map.of("reglages", reglages));
        return admin(p);
    }

    private static ReglagesCalculateur effectifs(ParametresSite p) {
        return p.getCalculateurClimatisation() == null ? ReglagesCalculateur.DEFAUT : p.getCalculateurClimatisation();
    }

    private static ReglagesAdmin admin(ParametresSite p) {
        return new ReglagesAdmin(p.getVersion(), effectifs(p), ReglagesCalculateur.DEFAUT,
                p.getCalculateurClimatisation() != null);
    }
}
