package sn.boutique.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import sn.boutique.media.StockageMedia.FichierDistant;
import sn.boutique.media.StockageMedia.TypeRessource;

/** Frein de sécurité : une base qui ne cite aucun fichier (vide, ou mauvaise base) ne fait rien supprimer. */
class NettoyageOrphelinsBaseVideTest {

    @Test
    void aucuneSuppressionQuandLaBaseNeCiteRien() {
        StockageMedia stockage = mock(StockageMedia.class);
        when(stockage.lister("electromenager/", TypeRessource.IMAGE))
                .thenReturn(List.of(new FichierDistant("electromenager/produits/a", TypeRessource.IMAGE, 10)));
        ProprietesMedias proprietes = mock(ProprietesMedias.class, Mockito.RETURNS_DEEP_STUBS);
        when(proprietes.dossierRacine()).thenReturn("electromenager");
        when(proprietes.videos().delaiDeclaration()).thenReturn(Duration.ofHours(1));
        MediaOrphelin ancien = mock(MediaOrphelin.class);
        when(ancien.getIdPublic()).thenReturn("electromenager/produits/a");
        when(ancien.getDateCreation()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        MediaOrphelinDepot orphelins = mock(MediaOrphelinDepot.class);
        when(orphelins.findAll()).thenReturn(List.of(ancien));

        var rapport = new NettoyageOrphelins(stockage, proprietes, orphelins, mock(SignatureEnvoiVideoDepot.class),
                mock(ReferencesMedias.class), Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC),
                Duration.ofDays(7)).executer(true);

        assertThat(rapport.refus()).contains("aucun fichier");
        verify(stockage, never()).supprimer(anyString(), any());
    }
}
