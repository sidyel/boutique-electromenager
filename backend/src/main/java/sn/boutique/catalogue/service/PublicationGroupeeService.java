package sn.boutique.catalogue.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.dto.PublicationGroupee.Action;
import sn.boutique.catalogue.dto.PublicationGroupee.Element;
import sn.boutique.catalogue.dto.PublicationGroupee.Rapport;
import sn.boutique.catalogue.dto.PublicationGroupee.Refus;
import sn.boutique.catalogue.dto.PublicationGroupee.Requete;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Produit;

/**
 * Publication ou masquage d'une sélection (200 produits au plus). Mêmes règles que le bouton de la fiche
 * ({@link ProduitAdminService#manques}) ; un produit retiré du catalogue ne se republie pas ici (choix du remplaçant sur sa
 * fiche). Chaque produit est traité dans sa propre transaction : un refus ou une modification concurrente n'empêche pas les
 * autres. Une ligne de journal par produit, une ligne récapitulative, et un seul vidage des caches publics à la fin.
 * La colonne {@code publie} de l'import CSV reste ignorée : publier est un geste volontaire dans l'administration.
 */
@Service
@RequiredArgsConstructor
public class PublicationGroupeeService {

    private final ProduitDepot produitDepot;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final PlatformTransactionManager transactions;

    private enum Issue { A_TRAITER, DEJA_FAIT, REFUSE }

    private record Evaluation(Issue issue, List<String> motifs) {
    }

    /** Ce que ferait le lot, sans rien changer. */
    public Rapport apercu(Requete requete) {
        TransactionTemplate lecture = new TransactionTemplate(transactions);
        lecture.setReadOnly(true);
        return lecture.execute(statut -> {
            Resultats r = new Resultats();
            for (Long id : distincts(requete)) {
                Optional<Produit> produit = produitDepot.findById(id);
                if (produit.isEmpty()) {
                    r.introuvables.add(id);
                    continue;
                }
                r.ranger(produit.get(), evaluer(produit.get(), requete.action()));
            }
            return r.rapport(requete.action(), false);
        });
    }

    /** Applique le lot produit par produit ; renvoie ce qui a été fait, laissé tel quel ou refusé. */
    public Rapport appliquer(Requete requete) {
        Resultats r = new Resultats();
        for (Long id : distincts(requete)) {
            try {
                new TransactionTemplate(transactions).executeWithoutResult(statut -> traiter(id, requete.action(), r));
            } catch (OptimisticLockingFailureException e) {
                String nom = produitDepot.findById(id).map(Produit::getNom).orElse("n° " + id);
                r.refus.add(new Refus(id, nom, List.of("modifié par quelqu'un d'autre pendant l'opération : réessayez")));
            }
        }
        Rapport rapport = r.rapport(requete.action(), true);
        new TransactionTemplate(transactions).executeWithoutResult(statut -> journal.enregistrer(
                requete.action() == Action.PUBLIER ? "PUBLICATION_GROUPEE" : "MASQUAGE_GROUPE", "Produit", "lot", null,
                Map.of("demandes", requete.ids().size(), "traites", rapport.traites().size(),
                        "dejaFaits", rapport.dejaFaits().size(), "refus", rapport.refus().size(),
                        "introuvables", rapport.introuvables().size())));
        if (!rapport.traites().isEmpty()) {
            // Hors transaction : vidage immédiat, une seule fois pour tout le lot
            evenements.publishEvent(new DonneesPubliquesModifiees((requete.action() == Action.PUBLIER ? "publication" : "masquage")
                    + " groupé(e) de " + rapport.traites().size() + " produit(s)"));
        }
        return rapport;
    }

    private void traiter(Long id, Action action, Resultats r) {
        Optional<Produit> trouve = produitDepot.findById(id);
        if (trouve.isEmpty()) {
            r.introuvables.add(id);
            return;
        }
        Produit produit = trouve.get();
        Evaluation evaluation = evaluer(produit, action);
        if (evaluation.issue() != Issue.A_TRAITER) {
            r.ranger(produit, evaluation);
            return;
        }
        produit.setActif(action == Action.PUBLIER);
        produitDepot.saveAndFlush(produit);
        journal.enregistrer(action == Action.PUBLIER ? "PRODUIT_PUBLIE" : "PRODUIT_MASQUE", "Produit", id,
                Map.of("actif", action != Action.PUBLIER), Map.of("actif", action == Action.PUBLIER),
                action == Action.PUBLIER ? "publication groupée" : "masquage groupé");
        // Rangé une fois l'écriture faite : une modification concurrente le range dans les refus, pas dans les deux listes
        r.ranger(produit, evaluation);
    }

    private static Evaluation evaluer(Produit produit, Action action) {
        if (action == Action.MASQUER) {
            return new Evaluation(produit.isActif() ? Issue.A_TRAITER : Issue.DEJA_FAIT, List.of());
        }
        if (produit.estRetire()) {
            return new Evaluation(Issue.REFUSE,
                    List.of("retiré du catalogue : remettez-le en vente depuis sa fiche (remplaçant et redirections)"));
        }
        if (produit.isActif()) {
            return new Evaluation(Issue.DEJA_FAIT, List.of());
        }
        List<String> manques = ProduitAdminService.manques(produit);
        return manques.isEmpty() ? new Evaluation(Issue.A_TRAITER, List.of())
                : new Evaluation(Issue.REFUSE, manques.stream().map(m -> "il manque " + m).toList());
    }

    private static List<Long> distincts(Requete requete) {
        return new ArrayList<>(new LinkedHashSet<>(requete.ids()));
    }

    private static final class Resultats {
        final List<Element> traites = new ArrayList<>();
        final List<Element> dejaFaits = new ArrayList<>();
        final List<Refus> refus = new ArrayList<>();
        final List<Long> introuvables = new ArrayList<>();

        void ranger(Produit p, Evaluation e) {
            switch (e.issue()) {
                case A_TRAITER -> traites.add(new Element(p.getId(), p.getNom(), p.getSlug()));
                case DEJA_FAIT -> dejaFaits.add(new Element(p.getId(), p.getNom(), p.getSlug()));
                case REFUSE -> refus.add(new Refus(p.getId(), p.getNom(), e.motifs()));
            }
        }

        Rapport rapport(Action action, boolean applique) {
            return new Rapport(action, applique, List.copyOf(traites), List.copyOf(dejaFaits), List.copyOf(refus),
                    List.copyOf(introuvables));
        }
    }
}
