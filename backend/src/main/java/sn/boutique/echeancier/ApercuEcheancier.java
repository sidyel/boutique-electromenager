package sn.boutique.echeancier;

import java.util.LinkedHashSet;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.commande.depot.ZoneLivraisonDepot;
import sn.boutique.commande.modele.ZoneLivraison;
import sn.boutique.panier.modele.LignePanier;
import sn.boutique.panier.modele.LignePanierPack;
import sn.boutique.panier.service.PanierService;
import sn.boutique.panier.service.PanierService.Demandeur;

/** Les versements proposés au client pour son panier actuel, avant qu'il ne commande. */
@Service
@RequiredArgsConstructor
public class ApercuEcheancier {

    private final PanierService panierService;
    private final ZoneLivraisonDepot zoneDepot;
    private final EcheancierService echeancier;

    @Transactional
    public EcheancierService.Propositions pour(Demandeur demandeur, Long zoneId) {
        var panier = panierService.panierPourCommande(demandeur).orElse(null);
        if (panier == null || panier.estVide()) {
            return new EcheancierService.Propositions(false, false, null, null, java.util.List.of(), false);
        }
        ZoneLivraison zone = zoneId == null ? null : zoneDepot.findById(zoneId).filter(ZoneLivraison::isActif).orElse(null);
        long total = panierService.calculer(panier, zone).total();
        Set<Long> produits = new LinkedHashSet<>();
        for (LignePanier ligne : panier.getLignes()) {
            produits.add(ligne.getVariante().getProduit().getId());
        }
        for (LignePanierPack ligne : panier.getPacks()) {
            ligne.getPack().elementsOrdonnes().stream().filter(e -> e.estProduit())
                    .forEach(e -> produits.add(e.getVariante().getProduit().getId()));
        }
        return echeancier.proposer(total, produits);
    }
}
