package sn.boutique.serveur;

import java.io.PrintStream;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.utilisateur.PremierSuperAdminService;
import sn.boutique.media.NettoyageOrphelins;
import sn.boutique.media.NettoyageOrphelins.Etat;
import sn.boutique.media.StockageIndisponibleException;
import sn.boutique.noyau.csp.RapportsCspService;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Exécute la commande demandée (voir {@link ModeCommande}) et fixe le code de sortie : 0 réussite, 1 refus.
 * La sortie ne contient aucun secret.
 */
@Component
@ConditionalOnProperty(name = ModeCommande.PROPRIETE)
public class ExecutionCommande implements ApplicationRunner, ExitCodeGenerator {

    /** Heure de Dakar (UTC). */
    private static final DateTimeFormatter JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneOffset.UTC);

    private final Environment environnement;
    private final PremierSuperAdminService premierSuperAdmin;
    private final NettoyageOrphelins nettoyage;
    private final JournalAdministration journal;
    private final RapportsCspService csp;
    private final PrintStream sortie;
    private int code;

    @Autowired
    public ExecutionCommande(Environment environnement, PremierSuperAdminService premierSuperAdmin,
                             NettoyageOrphelins nettoyage, JournalAdministration journal, RapportsCspService csp) {
        this(environnement, premierSuperAdmin, nettoyage, journal, csp, System.out);
    }

    ExecutionCommande(Environment environnement, PremierSuperAdminService premierSuperAdmin,
                      NettoyageOrphelins nettoyage, JournalAdministration journal, RapportsCspService csp,
                      PrintStream sortie) {
        this.environnement = environnement;
        this.premierSuperAdmin = premierSuperAdmin;
        this.nettoyage = nettoyage;
        this.journal = journal;
        this.csp = csp;
        this.sortie = sortie;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        String commande = environnement.getProperty(ModeCommande.PROPRIETE, "");
        try {
            switch (commande) {
                case "premier-admin" -> premierAdmin();
                case "medias" -> medias();
                case "csp" -> csp();
                default -> {
                    sortie.println("Commande inconnue : « " + commande + " ».");
                    code = 1;
                }
            }
        } catch (RegleMetierException | StockageIndisponibleException e) {
            sortie.println("REFUSÉ : " + e.getMessage());
            code = 1;
        }
    }

    private void premierAdmin() {
        var resultat = premierSuperAdmin.creer(environnement.getProperty("boutique.serveur.email"),
                environnement.getProperty("boutique.serveur.prenom"), environnement.getProperty("boutique.serveur.nom"));
        sortie.println("Super-administrateur créé (compte " + resultat.utilisateurId() + ").");
        sortie.println("Lien d'invitation envoyé à " + resultat.emailMasque() + ", valable " + resultat.validite() + ".");
        sortie.println("À la première connexion : second facteur et codes de secours obligatoires.");
        sortie.println("E-mail non reçu : utiliser « Mot de passe oublié » avec cette adresse.");
    }

    /** Essai à blanc, sauf {@code BOUTIQUE_SERVEUR_SUPPRIMER=oui} exactement. */
    private void medias() {
        boolean supprimer = "oui".equals(environnement.getProperty("boutique.serveur.supprimer"));
        var rapport = nettoyage.executer(supprimer);
        sortie.println((supprimer ? "NETTOYAGE RÉEL" : "ESSAI À BLANC (aucun fichier supprimé)")
                + " du dossier « " + rapport.dossier() + " », délai de grâce " + rapport.delaiGrace().toDays() + " jours.");
        rapport.lignes().forEach(ligne -> sortie.println("  " + ligne.etat() + "  " + ligne.type() + "  "
                + ligne.idPublic() + "  (" + ligne.octets() / 1024 + " Ko, repéré le " + JOUR.format(ligne.repereLe())
                + (ligne.etat() == Etat.EN_ATTENTE ? ", supprimable à partir du " + JOUR.format(ligne.supprimableLe()) : "")
                + ")"));
        sortie.println("Fichiers dans le dossier : " + rapport.examines() + " ; orphelins : " + rapport.lignes().size()
                + " (en attente " + rapport.compter(Etat.EN_ATTENTE) + ", supprimables " + rapport.compter(Etat.SUPPRIMABLE)
                + ", supprimés " + rapport.compter(Etat.SUPPRIME) + ", échecs " + rapport.compter(Etat.ECHEC) + ").");
        if (rapport.horsDossier() > 0) {
            sortie.println(rapport.horsDossier() + " entrée(s) d'un autre dossier dans media_orphelin : ignorées.");
        }
        if (rapport.refus() != null) {
            sortie.println("REFUSÉ : aucune suppression, " + rapport.refus());
            code = 1;
            return;
        }
        if (supprimer) {
            journal.enregistrer("MEDIAS_ORPHELINS_SUPPRIMES", null, null, null,
                    Map.of("supprimes", rapport.compter(Etat.SUPPRIME), "echecs", rapport.compter(Etat.ECHEC)),
                    "commande exécutée sur le serveur");
            if (rapport.compter(Etat.ECHEC) > 0) {
                code = 1;
            }
        } else if (rapport.compter(Etat.SUPPRIMABLE) > 0) {
            sortie.println("Pour supprimer les fichiers « SUPPRIMABLE » : relancer avec --supprimer.");
        }
    }

    private void csp() {
        int jours = Math.clamp(environnement.getProperty("boutique.serveur.jours", Integer.class, 14), 1, 90);
        var resumes = csp.resumer(jours);
        sortie.println("Violations de la CSP signalées sur les " + jours + " derniers jours :");
        if (resumes.isEmpty()) {
            sortie.println("  aucune. Attention : sans visite ni test des pages, cela ne prouve rien.");
        }
        resumes.forEach(r -> sortie.println("  " + r.nombre() + " × " + r.directive() + "  " + r.origine() + "  (pages : "
                + r.pages() + " ; dernier : " + r.dernierJour() + (r.blocage() ? " ; BLOQUÉ" : "") + ")"));
    }

    @Override
    public int getExitCode() {
        return code;
    }
}
