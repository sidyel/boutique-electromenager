package sn.boutique.installation.depot;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import sn.boutique.installation.modele.Prestation;

public interface PrestationDepot extends JpaRepository<Prestation, Long> {

    Optional<Prestation> findByCode(String code);
}
