import com.rte.server.Ctx;
import com.rte.server.game.Server;
import com.rte.server.py.*;
import java.util.*;

/**
 * Check for WorldService.performAction "sell": with two objects on one tile, the one named in the request
 * goes. Run from rte-java/:
 *   javac -nowarn -encoding UTF-8 -d out $(find src -name "*.java") test/SellTest.java
 *   java -cp out SellTest
 */
public class SellTest {
    static PyDict obj(long id, String name, String pos) {
        PyDict o = new PyDict(); o.put("id", id); o.put("itemName", name); o.put("position", pos); return o;
    }
    static void sell(String name, String pos) {
        PyDict p1 = new PyDict(); p1.put("itemName", name); p1.put("position", pos); p1.put("id", 0L);
        PyList params = new PyList(); params.add("sell"); params.add(p1); params.add(new PyList());
        Server.performWorldResponse(params);
    }
    static String names(PyList objs) {
        StringBuilder b = new StringBuilder();
        for (Object o : objs) b.append(((Map<?, ?>) o).get("itemName")).append(' ');
        return b.toString().trim();
    }
    public static void main(String[] a) {
        PyList objs = new PyList();
        objs.add(obj(1, "bricks_pink", "57,57,0"));   // listed first, same tile
        objs.add(obj(2, "Barracks 01", "57,57,0"));
        objs.add(obj(3, "tree46", "80,83,0"));
        PyDict world = new PyDict(); world.put("objects", objs); world.put("globalObjectId", 3L);
        PyDict userInfo = new PyDict(); userInfo.put("world", world);
        PyDict userObject = new PyDict(); userObject.put("userInfo", userInfo);
        PyDict session = new PyDict(); session.put("user_object", userObject);
        Ctx.set(new Ctx(session, "test", null));

        sell("Barracks 01", "57,57,0");
        if (!names(objs).equals("bricks_pink tree46")) throw new AssertionError("sold the wrong object: " + names(objs));
        sell("unknown", "80,83,0");   // no name match: falls back to the first object on the tile
        if (!names(objs).equals("bricks_pink")) throw new AssertionError("position fallback failed: " + names(objs));
        System.out.println("SellTest OK");
    }
}
