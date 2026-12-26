package sn.boutique.catalogue.service;

import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.depot.VarianteProduitDepot;
import sn.boutique.catalogue.dto.ReferenceProduitAdmin;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Recherche exacte d'un produit par le SKU d'une variante ou par son slug, sans tenir compte de la casse. Contrairement
 * à la recherche de la liste (qui trouve aussi les correspondances partielles), une référence désigne un seul produit.
 */
@Service
@RequiredArgsConstructor
public class ReferenceProduitAdminService {

    private final ProduitDepot produitDepot;
    private final VarianteProduitDepot varianteDepot;

    @Transactional(readOnly = true)
    public ReferenceProduitAdmin trouver(String valeur) {
        String reference = valeur == null ? "" : valeur.strip();
        if (reference.isEmpty() || reference.length() > 220) {
            throw new ParametreInvalideException("valeur", "Indiquez un SKU ou un slug (220 caractères au plus).");
        }
        Optional<Produit> parSku = varianteDepot.findBySkuIgnoreCase(reference).map(VarianteProduit::getProduit);
        Optional<Produit> parSlug = produitDepot.findBySlug(reference.toLowerCase(Locale.ROOT));
        if (parSku.isPresent() && parSlug.isPresent() && !parSku.get().getId().equals(parSlug.get().getId())) {
            throw new ConflitException("REFERENCE_AMBIGUE", "« " + reference + " » est à la fois le SKU d'un produit et "
                    + "le slug d'un autre : utilisez un autre SKU du produit voulu.");
        }
        Produit produit = parSku.or(() -> parSlug)
                .orElseThrow(() -> new RessourceIntrouvableException("Produit", reference));
        return new ReferenceProduitAdmin(produit.getId(), produit.getSlug(), produit.getNom(), produit.isActif(),
                produit.getVariantes().stream().map(VarianteProduit::getSku).sorted(Comparator.naturalOrder()).toList(),
                parSku.isPresent() ? "SKU" : "SLUG");
    }
}
