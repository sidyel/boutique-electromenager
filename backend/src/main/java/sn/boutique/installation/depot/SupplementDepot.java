package sn.boutique.installation.depot;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import sn.boutique.installation.modele.Supplement;

public interface SupplementDepot extends JpaRepository<Supplement, Long> {

    Optional<Supplement> findByCode(String code);
}
