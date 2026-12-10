package sn.boutique.support;

import java.util.List;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.platform.commons.support.AnnotationSupport;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * Filet de sécurité contre les échecs du faux stockage qui survivent à leur test.
 * <p>
 * {@link FauxStockageMedia} est un bean unique, partagé par toute la suite ; {@code provoquerEchecs(1_000)} y règle un
 * compteur d'échecs. Si le test qui l'a réglé ne le consomme pas en entier, ou ne le remet pas à zéro, le test suivant
 * qui envoie une image reçoit un 503 (« stockage indisponible ») : un échec qui dépend de l'ordre d'exécution
 * (CLAUDE.md, règle 11). Les compteurs sont donc remis à zéro avant et après chaque test, sans toucher aux fichiers
 * stockés ({@code reinitialiser()} reste à la charge des tests qui les comptent).
 * <p>
 * Enregistrée automatiquement avec {@link RestaurationParametresSite} (service JUnit). Ne fait rien pour un test sans
 * contexte Spring.
 */
public class RestaurationStockageFaux implements BeforeEachCallback, AfterEachCallback {

    @Override
    public void beforeEach(ExtensionContext contexte) {
        retirerLesEchecs(contexte);
    }

    @Override
    public void afterEach(ExtensionContext contexte) {
        retirerLesEchecs(contexte);
    }

    private static void retirerLesEchecs(ExtensionContext contexte) {
        Class<?> classe = contexte.getRequiredTestClass();
        boolean spring = AnnotationSupport.findRepeatableAnnotations(classe, ExtendWith.class).stream()
                .anyMatch(e -> List.of(e.value()).contains(SpringExtension.class));
        if (!spring) {
            return;
        }
        ApplicationContext application = SpringExtension.getApplicationContext(contexte);
        FauxStockageMedia stockage = application.getBeanProvider(FauxStockageMedia.class).getIfAvailable();
        if (stockage != null) {
            stockage.retirerLesEchecsProvoques();
        }
    }
}
