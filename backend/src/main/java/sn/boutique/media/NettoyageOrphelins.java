package sn.boutique.media;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import sn.boutique.media.StockageMedia.FichierDistant;
import sn.boutique.media.StockageMedia.TypeRessource;

/**
 * Nettoyage des fichiers orphelins du stockage (commande serveur {@code medias}).
 * <ul>
 *   <li><strong>essai à blanc par défaut</strong> : un rapport, aucun fichier supprimé ;</li>
 *   <li>seul le dossier de l'environnement ({@code boutique.medias.dossier-racine}) est lu et touché ;</li>
 *   <li>orphelin = présent sur le stockage et cité nulle part en base ({@link ReferencesMedias}) ;</li>
 *   <li>un fichier n'est supprimé que {@code delai-grace} après avoir été <strong>repéré</strong> comme orphelin
 *       (table {@code media_orphelin}) : chaque passage, même à blanc, note cette date ;</li>
 *   <li>un fichier de nouveau cité sort de la liste ; une vidéo dont l'envoi est encore possible est ignorée.</li>
 * </ul>
 */
@Slf4j
@Service
public class NettoyageOrphelins {

    static final String ORIGINE = "non cité en base, repéré par le nettoyage";
    private static final Duration DELAI_MINIMAL = Duration.ofDays(1);

    private final StockageMedia stockage;
    private final ProprietesMedias proprietes;
    private final MediaOrphelinDepot orphelins;
    private final SignatureEnvoiVideoDepot signatures;
    private final ReferencesMedias references;
    private final Clock horloge;
    private final Duration delaiGrace;

    NettoyageOrphelins(StockageMedia stockage, ProprietesMedias proprietes, MediaOrphelinDepot orphelins,
                       SignatureEnvoiVideoDepot signatures, ReferencesMedias references, Clock horloge,
                       @Value("${boutique.medias.nettoyage.delai-grace:7d}") Duration delaiGrace) {
        if (delaiGrace.compareTo(DELAI_MINIMAL) < 0) {
            throw new IllegalStateException("boutique.medias.nettoyage.delai-grace : un jour au moins.");
        }
        this.stockage = stockage;
        this.proprietes = proprietes;
        this.orphelins = orphelins;
        this.signatures = signatures;
        this.references = references;
        this.horloge = horloge;
        this.delaiGrace = delaiGrace;
    }

    public enum Etat {
        /** Orphelin depuis moins que le délai de grâce. */
        EN_ATTENTE,
        /** Délai écoulé : sera supprimé par un passage réel. */
        SUPPRIMABLE,
        SUPPRIME,
        ECHEC
    }

    public record Ligne(String idPublic, TypeRessource type, long octets, Instant repereLe, Instant supprimableLe,
                        Etat etat) {
    }

    /**
     * @param reel        vrai si les suppressions étaient demandées
     * @param examines    fichiers présents dans le dossier de l'environnement
     * @param horsDossier entrées de {@code media_orphelin} qui désignent un autre dossier : jamais touchées
     * @param refus       raison pour laquelle aucune suppression n'a été faite ; null sinon
     */
    public record Rapport(boolean reel, String dossier, Duration delaiGrace, int examines, List<Ligne> lignes,
                          int horsDossier, String refus) {

        public long compter(Etat etat) {
            return lignes.stream().filter(ligne -> ligne.etat() == etat).count();
        }
    }

    public Rapport executer(boolean supprimer) {
        String prefixe = proprietes.dossierRacine() + "/";
        Instant maintenant = horloge.instant();

        Map<String, FichierDistant> presents = new LinkedHashMap<>();
        for (TypeRessource type : TypeRessource.values()) {
            stockage.lister(prefixe, type).stream()
                    // Redit ici : rien hors du dossier, quoi que réponde le stockage
                    .filter(fichier -> fichier.idPublic().startsWith(prefixe))
                    .forEach(fichier -> presents.put(fichier.idPublic(), fichier));
        }
        List<String> citations = references.citant(prefixe);
        Set<String> envoisEnCours = signatures.findAll().stream()
                .filter(s -> !s.estUtilisee()
                        && s.getDateExpiration().plus(proprietes.videos().delaiDeclaration()).isAfter(maintenant))
                .map(SignatureEnvoiVideo::getIdPublic)
                .collect(Collectors.toSet());

        // Base vide ou mauvaise base : tout paraîtrait orphelin
        String refus = supprimer && citations.isEmpty() && !presents.isEmpty()
                ? "la base ne cite aucun fichier du dossier : base vide ou mauvaise base ?" : null;

        int horsDossier = 0;
        Map<String, MediaOrphelin> connus = new LinkedHashMap<>();
        for (MediaOrphelin orphelin : orphelins.findAll()) {
            String id = orphelin.getIdPublic();
            if (!id.startsWith(prefixe)) {
                horsDossier++;
            } else if (estCite(id, citations) || !presents.containsKey(id)) {
                // De nouveau utilisé, ou déjà disparu du stockage
                orphelins.delete(orphelin);
            } else {
                connus.put(id, orphelin);
            }
        }

        List<Ligne> lignes = new ArrayList<>();
        for (FichierDistant fichier : presents.values()) {
            String id = fichier.idPublic();
            if (envoisEnCours.contains(id) || estCite(id, citations)) {
                continue;
            }
            MediaOrphelin orphelin = connus.computeIfAbsent(id,
                    cle -> orphelins.save(new MediaOrphelin(cle, fichier.type(), ORIGINE)));
            Instant repere = orphelin.getDateCreation();
            Instant echeance = repere.plus(delaiGrace);
            Etat etat = echeance.isAfter(maintenant) ? Etat.EN_ATTENTE : Etat.SUPPRIMABLE;
            if (etat == Etat.SUPPRIMABLE && supprimer && refus == null) {
                etat = supprimer(orphelin);
            }
            lignes.add(new Ligne(id, fichier.type(), fichier.octets(), repere, echeance, etat));
        }
        lignes.sort(Comparator.comparing(Ligne::etat).thenComparing(Ligne::idPublic));
        return new Rapport(supprimer, proprietes.dossierRacine(), delaiGrace, presents.size(), List.copyOf(lignes),
                horsDossier, refus);
    }

    private Etat supprimer(MediaOrphelin orphelin) {
        try {
            stockage.supprimer(orphelin.getIdPublic(), orphelin.getTypeRessource());
            orphelins.delete(orphelin);
            return Etat.SUPPRIME;
        } catch (RuntimeException e) {
            log.warn("Nettoyage : suppression de {} en échec ({})", orphelin.getIdPublic(), e.getMessage());
            orphelin.echec(1, e.getMessage());
            orphelins.save(orphelin);
            return Etat.ECHEC;
        }
    }

    private static boolean estCite(String idPublic, List<String> citations) {
        return citations.stream().anyMatch(valeur -> valeur.contains(idPublic));
    }
}
