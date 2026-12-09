package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import sn.boutique.media.StockageIndisponibleException;
import sn.boutique.support.FauxStockageMedia;
import sn.boutique.media.StockageMedia;

/**
 * Les échecs programmés sur le faux stockage ne survivent pas à leur test (règle 11). Ordre fixé pour ce test seul :
 * le premier laisse volontairement 1 000 échecs, le second vérifie qu'un envoi réussit.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RestaurationStockageFauxTest extends CatalogueTestBase {

    @Autowired
    FauxStockageMedia stockage;

    @Test
    @Order(1)
    void unTestQuiLaisseDesEchecsProgrammesLesVoitFonctionner() {
        stockage.provoquerEchecs(1_000);
        assertThatThrownBy(() -> stockage.supprimer("x", StockageMedia.TypeRessource.IMAGE))
                .isInstanceOf(StockageIndisponibleException.class);
    }

    @Test
    @Order(2)
    void leTestSuivantNeLesVoitPlus() {
        assertThat(stockage.lister("inexistant", StockageMedia.TypeRessource.IMAGE)).isEmpty();
    }
}
