import corp.bewolf.compagnon.*;
import java.util.*;

/** Imprime le corps exact qu'envoie l'application, pour le rejouer depuis le telephone. */
public final class Dump {
    public static void main(String[] args) {
        Persona p = new Persona();
        List<Turn> histoire = new ArrayList<Turn>();
        histoire.add(new Turn(Turn.USER, "Salut"));
        histoire.add(new Turn(Turn.ASSISTANT, "Te revoila. J'attendais que tu te montres."));
        System.out.println(Brain.request(p, Arrays.asList("Il s'appelle Sigma."), histoire, "Salut"));
    }
}
