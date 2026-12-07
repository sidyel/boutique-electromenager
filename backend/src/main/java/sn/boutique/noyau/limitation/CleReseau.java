package sn.boutique.noyau.limitation;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

/**
 * Clé de limitation d'un client à partir de son adresse. En IPv6, un abonné reçoit un préfixe /64 entier : il peut changer
 * d'adresse à chaque requête, la clé est donc le /64. Une adresse IPv4 (même écrite « ::ffff:… ») reste elle-même.
 * <p>
 * À utiliser pour <strong>toute</strong> limite ou verrouillage par adresse ; les journaux gardent l'adresse complète.
 * nginx applique la même règle à ses zones ({@code infra/nginx/default.conf.template}).
 */
public final class CleReseau {

    private static final int OCTETS_PREFIXE = 8;

    private CleReseau() {
    }

    public static String de(String adresse) {
        // Seul un littéral IPv6 contient « : » : aucune résolution DNS n'est possible ici
        if (adresse == null || adresse.indexOf(':') < 0) {
            return adresse;
        }
        try {
            int zone = adresse.indexOf('%');
            InetAddress lue = InetAddress.getByName(zone < 0 ? adresse : adresse.substring(0, zone));
            if (!(lue instanceof Inet6Address)) {
                return lue.getHostAddress();
            }
            byte[] octets = lue.getAddress();
            Arrays.fill(octets, OCTETS_PREFIXE, octets.length, (byte) 0);
            return InetAddress.getByAddress(octets).getHostAddress();
        } catch (UnknownHostException e) {
            return adresse;
        }
    }
}
