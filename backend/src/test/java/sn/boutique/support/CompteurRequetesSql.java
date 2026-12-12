package sn.boutique.support;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Compte les requêtes SQL envoyées à la base, pour détecter les N+1 dans les tests.
 * <p>
 * Enveloppe la {@link DataSource} : chaque {@code prepareStatement}, {@code prepareCall} ou
 * {@code createStatement} compte pour une requête. Contrairement aux statistiques d'Hibernate, les
 * requêtes natives ({@code JdbcClient}) sont aussi comptées. Seules les requêtes du fil qui a appelé
 * {@link #reinitialiser()} comptent : les tâches planifiées de l'application (expirations, rappels, flux…) tournent
 * en parallèle des tests, et une requête de l'une d'elles pendant la mesure faussait le total au gré de l'heure.
 * <pre>
 * CompteurRequetesSql.reinitialiser();
 * mockMvc.perform(get("/api/categories"));
 * assertThat(CompteurRequetesSql.nombre()).isEqualTo(1);
 * </pre>
 */
public final class CompteurRequetesSql implements BeanPostProcessor {

    private static final AtomicInteger COMPTEUR = new AtomicInteger();
    /** Fil du test qui mesure (MockMvc exécute la requête dans ce même fil). */
    private static volatile Thread filSuivi;
    private static final Set<String> CREATIONS_DE_REQUETE = Set.of("prepareStatement", "prepareCall", "createStatement");

    public static void reinitialiser() {
        filSuivi = Thread.currentThread();
        COMPTEUR.set(0);
    }

    public static int nombre() {
        return COMPTEUR.get();
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String nom) {
        if (bean instanceof DataSource source && !Proxy.isProxyClass(bean.getClass())) {
            return envelopper(source, DataSource.class, (cible, methode, arguments) -> {
                Object resultat = appeler(cible, methode, arguments);
                return resultat instanceof Connection connexion ? envelopperConnexion(connexion) : resultat;
            });
        }
        return bean;
    }

    private static Connection envelopperConnexion(Connection connexion) {
        return envelopper(connexion, Connection.class, (cible, methode, arguments) -> {
            if (CREATIONS_DE_REQUETE.contains(methode.getName()) && Thread.currentThread() == filSuivi) {
                COMPTEUR.incrementAndGet();
            }
            return appeler(cible, methode, arguments);
        });
    }

    @FunctionalInterface
    private interface Interception<T> {
        Object intercepter(T cible, Method methode, Object[] arguments) throws Throwable;
    }

    @SuppressWarnings("unchecked")
    private static <T> T envelopper(T cible, Class<T> type, Interception<T> interception) {
        InvocationHandler gestionnaire = (proxy, methode, arguments) -> interception.intercepter(cible, methode, arguments);
        return (T) Proxy.newProxyInstance(CompteurRequetesSql.class.getClassLoader(), new Class<?>[] {type}, gestionnaire);
    }

    private static Object appeler(Object cible, Method methode, Object[] arguments) throws Throwable {
        try {
            return methode.invoke(cible, arguments);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
