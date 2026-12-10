package sn.boutique.contenu.service;

import java.util.LinkedHashMap;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.noyau.erreur.ConflitException;

/** Réglages des interventions : numéros marchands de la boutique et conservation des photos. */
@Service
@RequiredArgsConstructor
public class ReglagesInterventionsService {

    private final ParametresSiteDepot depot;
    private final JournalAdministration journal;

    public record Reglages(long version, String numeroWave, String numeroOrangeMoney, int conservationPhotosMois) {
    }

    @Transactional(readOnly = true)
    public Reglages lire() {
        return reglages(depot.lire());
    }

    /** Même mécanique que les autres sections : version lue (409), journal de l'avant et de l'après. */
    @Transactional
    public Reglages modifier(long versionLue, String numeroWave, String numeroOrangeMoney, int conservationPhotosMois) {
        ParametresSite p = depot.lire();
        if (p.getVersion() != versionLue) {
            throw new ConflitException("MODIFICATION_CONCURRENTE",
                    "Les paramètres ont été modifiés par quelqu'un d'autre. Rechargez la page puis recommencez : rien n'a été écrasé.");
        }
        Reglages avant = reglages(p);
        p.setNumeroMarchandWave(nettoyer(numeroWave));
        p.setNumeroMarchandOrangeMoney(nettoyer(numeroOrangeMoney));
        p.setConservationPhotosMois(conservationPhotosMois);
        depot.saveAndFlush(p);
        Reglages apres = reglages(p);
        journal.enregistrer("PARAMETRES_INTERVENTIONS_MODIFIES", "ParametresSite", "interventions", valeurs(avant),
                valeurs(apres));
        return apres;
    }

    private static Reglages reglages(ParametresSite p) {
        return new Reglages(p.getVersion(), p.getNumeroMarchandWave(), p.getNumeroMarchandOrangeMoney(),
                p.getConservationPhotosMois());
    }

    private static Map<String, Object> valeurs(Reglages r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("numeroWave", r.numeroWave());
        v.put("numeroOrangeMoney", r.numeroOrangeMoney());
        v.put("conservationPhotosMois", r.conservationPhotosMois());
        return v;
    }

    private static String nettoyer(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.strip();
    }
}
