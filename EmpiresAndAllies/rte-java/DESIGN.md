# RTE Java server — design & conventions

Goal: a drop-in Java replacement for the Python Raise The Empires server
(`/tmp/rte/*.py`, mainly `empires-server.py`, `battle_engine.py`, `quest_engine.py`,
`state_machine.py`, `game_settings.py`, `save_engine.py`, `save_migration.py`,
`quest_settings.py`, `language_settings.py`) that runs inside the Android app.

The Python code is the **specification**. Port it faithfully, function by function, keeping
names (camelCase in Java), order of operations, and side effects on the session. Do not
"improve" game logic. Keep a comment `// py: <file>:<function>` above each ported function.

## Constraints
* Plain Java 17, **no third-party libraries**, no Android APIs (so it runs on desktop JVM for
  tests and on Android). Build: `javac -d out $(find src -name '*.java')`.
* Source root: `/tmp/jrte/src`, package root `com.rte.server`.
* Tests: `/tmp/jrte/test` (plain `main()` test programs, no JUnit), package `com.rte.server.test`.

## Value model (dynamic, mirrors Python)
| Python | Java |
|---|---|
| None | `null` |
| bool | `Boolean` |
| int | `Long` (always Long, never Integer) |
| float | `Double` |
| str | `String` |
| list / tuple | `PyList` (extends `ArrayList<Object>`); tuples are `PyList` too (session stores tuples, msgspec turned them into lists) |
| dict | `PyDict` (extends `LinkedHashMap<Object,Object>`, insertion order like Python). Keys are usually String but may be Long. |
| datetime | `java.time.LocalDateTime` |
| bytes | `byte[]` |
| pyamf ASObject / typed object | `PyDict` (typed objects: `AmfTypedObject extends PyDict` with `className`) |
| msgspec Struct `BattleContext` | `PyDict` with key `"type"="BattleContext"` plus its fields (that is how msgspec encodes it; see `battle_engine.BattleContext`) |

Attribute access on request params in Python (`reqq.params[0].id`, `.get('x')`) → `Py.get(dict,"id")`.

## Runtime API (`com.rte.server.py`) — implemented by the runtime task
```java
final class Py {
  static boolean truthy(Object o);               // Python truthiness
  static boolean eq(Object a, Object b);         // Python ==  (1 == 1.0 true, list/dict deep)
  static int compare(Object a, Object b);        // Python <,> for numbers/strings/lists
  static Object get(Object dictOrObj, Object key);             // d[key], KeyError -> PyException
  static Object get(Object dict, Object key, Object dflt);     // d.get(key, dflt)
  static Object getItem(Object seq, long index);               // supports negative index
  static long asLong(Object o); static double asDouble(Object o); static String str(Object o); // str() like Python (True, None, 1.0)
  static Object add(Object a, Object b), sub(..), mul(..), truediv(..), floordiv(..), mod(..), neg(..); // numeric tower int/float, str/list concat for add
  static long pyRound(double x);                 // Python round() banker's rounding -> int
  static Object roundN(double x, int n);         // round(x, n) -> float
  static Object deepCopy(Object o);              // copy.deepcopy
  static PyList list(Object... items); static PyDict dict(Object... kv);
  static boolean contains(Object container, Object item);      // `in`
  static long len(Object o);
  static String repr(Object o);
}
class PyException extends RuntimeException { String pyType; }   // KeyError, IndexError, ValueError...
final class PyRandom {          // bit-exact CPython `random` module (Mersenne Twister)
  void seed(long n);            // random.seed(int) semantics (init_by_array of abs(n) 32-bit words)
  double random(); long randrange(long start, long stop); long randrange(long stop);
  long randint(long a, long b); Object choice(List<?> seq); List<Object> choices(List<?> pop, List<? extends Number> weights, int k);
  void shuffle(List<?> x); double uniform(double a, double b);
  static PyRandom global();     // shared instance = Python module-level random
}
final class Clock { static LocalDateTime now(); static void setFixed(LocalDateTime t); /* null = real time */ }
final class Json { static Object parse(String s); static String dump(Object o); } // json.loads/json.dumps (ints→Long, floats→Double, objects→PyDict, arrays→PyList); dump like Python json.dumps default separators (", ", ": ")
final class TaggedJson { static Object load(Object parsedJson); static Object dump(Object value); } // corpus tag format, see tools/record_server.py tag()
```

## Request context (replaces Flask `session` / `request`)
`com.rte.server.Ctx` holds the current player's session dict for the duration of a gateway call:
```java
final class Ctx {
  static PyDict session();          // flask.session (mutable; persisted after the call)
  static String sid();              // session.sid
  static GameData game();           // loaded game settings etc. (singleton)
}
```
Python `session["x"]` → `Ctx.session().get("x")` via `Py.get`, assignments → `Ctx.session().put(...)`.

## AMF / gateway (`com.rte.server.amf`)
* `AmfDecoder`/`AmfEncoder` for AMF0 + AMF3 (Flash Remoting envelope). Decoded values follow
  the value model above. ECMA arrays with keys "0".."n-1" become `PyList`
  (same as `_ruffle_fix_arrays` in empires-server.py).
* Encoding of responses must match pyamf's choices: AMF3 integers for ints in 29-bit range else
  double; **no object/string reference tables** for objects (Ruffle cannot read object
  references; see `_pyamf_codec.Context.getObjectReference = -1` patch). Strings may use refs
  only if pyamf did — check corpus bytes.

## Parity testing
Corpus: `/tmp/jrte/corpus/*.jsonl`, one record per gateway call
(`tools/record_server.py`): `req_b64`, `resp_b64`, `session_before`, `session_after`
(tagged JSON), `now` (fixed clock), `seed` (`random.seed(seed)` before the call).
The parity test replays each record: set Clock + PyRandom.global().seed(seed), load
session_before, run the Java gateway on req bytes, then compare (a) decoded Java response vs
decoded Python response (structural, floats within 1e-9) and (b) Java session vs session_after.

## Module ownership
| Python | Java package / class |
|---|---|
| game_settings.py, quest_settings.py, language_settings.py | `com.rte.server.game.GameSettings`, `QuestSettings`, `Language` |
| save_engine.py (non-Flask helpers), save_migration.py | `com.rte.server.game.SaveEngine`, `SaveMigration` |
| state_machine.py | `com.rte.server.game.StateMachine` |
| quest_engine.py | `com.rte.server.game.QuestEngine` |
| battle_engine.py | `com.rte.server.game.BattleEngine` |
| empires-server.py handlers (post_gateway dispatch + *_response functions) | `com.rte.server.Gateway` (+ `Handlers*.java`) |
| HTTP server, /mobile page, session store | `com.rte.server.http.*`, `com.rte.server.store.*` |

## Porting conventions (all module agents)
* Skeletons exist in `src/com/rte/server/game/*.java` (generated by `tools/gen_skeleton.py`):
  Python `foo_bar(a, b=1)` in `quest_engine.py` → `QuestEngine.fooBar(Object a)` and
  `fooBar(Object a, Object b)` (one overload per default), `*args` → `Object...`.
  All params/returns are `Object` (use the value model). **Keep every generated signature** —
  other modules call them. You may add private helpers and extra overloads. Replace each
  `throw new TodoPort(...)` body with the real port. Module globals are `public static Object`
  fields — initialise them in a `static {}` block or a `public static void init()` method
  (document which; data files are read from `Ctx.gameDir`).
* `empires-server.py` → `Server.java` (same rules). Flask route functions that only serve files
  can stay TodoPort (the HTTP layer handles them); port every function that the gateway uses.
* Cross-module calls: call the other class's static method by the convention above even if it is
  still TodoPort. Python `from x import y` aliases resolve to the module where `y` is defined.
* `session` → `Ctx.session()` (a PyDict), `session.sid` → `Ctx.sid()`, `request.args` →
  `Ctx.get().args`. `print(...)` → `Log.d(...)` is not available; use `System.out.println` sparingly
  (it costs time on phones) — prefer dropping debug prints.
* Python exceptions: raise `PyException` (or the generated nested exception classes). Code that
  relies on KeyError/IndexError being raised by dict/list access must still behave the same —
  use `Py.get` / `Py.getItem`, which throw.
* Dict mutation while iterating, `dict.items()` ordering, `list.sort(key=...)` (stable sort!),
  integer vs float results: be exact. `time`/`datetime.now()` → `Clock.now()`;
  `random.*` → `PyRandom.global()`. timestamps: `datetime.now().timestamp()` uses local time zone —
  use `Clock.toTimestamp(LocalDateTime)` (add it to Clock if missing: system default zone).
* Compile: `cd /tmp/jrte && rm -rf out && mkdir out && javac -nowarn -d out $(find src -name '*.java')`.
  The whole tree must keep compiling. Other agents edit other files concurrently — only touch
  your own files (and add small missing helpers to `com.rte.server.py.Py` only if unavoidable,
  appending new static methods without changing existing ones).
* Behavioural tests: write `test/com/rte/server/test/<Module>Test.java` with main(); use the
  corpus (`corpus/*.jsonl`, sessions in TaggedJson format) where useful. The full parity test
  (Java gateway vs Python responses) is built by the infra agent.
