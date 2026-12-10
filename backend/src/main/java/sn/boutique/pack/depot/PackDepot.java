package sn.boutique.pack.depot;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import sn.boutique.pack.modele.Pack;

public interface PackDepot extends JpaRepository<Pack, Long> {

    Optional<Pack> findBySlug(String slug);

    boolean existsBySkuIgnoreCase(String sku);

    List<Pack> findByActifTrueOrderByNomAsc();

    List<Pack> findAllByOrderByNomAsc();

    /** Verrou : deux envois de photos simultanés ne dépassent pas la limite à eux deux. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Pack p where p.id = :id")
    Optional<Pack> verrouiller(@Param("id") long id);
}
