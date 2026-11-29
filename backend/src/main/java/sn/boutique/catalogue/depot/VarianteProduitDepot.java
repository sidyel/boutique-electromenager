package sn.boutique.catalogue.depot;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import sn.boutique.catalogue.modele.VarianteProduit;

public interface VarianteProduitDepot extends JpaRepository<VarianteProduit, Long> {

    Optional<VarianteProduit> findBySku(String sku);

    Optional<VarianteProduit> findBySkuIgnoreCase(String sku);

    /** Export CSV : variantes avec leur produit, marque et catégorie, dans un ordre stable. */
    @org.springframework.data.jpa.repository.Query("""
            select v from VarianteProduit v join fetch v.produit p join fetch p.marque join fetch p.categorie
            order by p.slug, v.sku""")
    List<VarianteProduit> listerPourExport(org.springframework.data.domain.Pageable page);

    List<VarianteProduit> findByProduitIdAndActifTrueOrderByPrixAscIdAsc(Long produitId);
}
