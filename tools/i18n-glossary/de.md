# German glossary (game texts)

Used by tools/i18n.py translation passes. Keep every chunk consistent with this list.

Style
- Player is addressed with "du" (Bau, Sammle, Kämpfe, Gewinne; "dein Imperium"); the player is "Kommandant" ("Sir" -> "Kommandant").
- Short buttons / UI labels: infinitive or noun ("Kaufen", "Senden", "Einsammeln", "Teile senden", "Abbrechen").
- Mac is colloquial ("Boss" -> "Boss"). Villains use "du" and mock (insults ok).
- Natural German word order; no word-for-word calques. English loanwords only where German gamers use them (XP, Power-Up, Level, Upgrade, Drohne).
- German compounds run long: keep buttons and titles short; prefer a shorter synonym over a 30-letter compound.
- Keep {placeholders}, <tags>, \n exactly. Letters ä ö ü ß are in the game fonts. Apostrophe: always straight ' (CCSmash has no ’).
- Gender tokens {x,fem}/{x,masc}: use them as in English (er/sie).

Placeholders and case (important)
- Name forms ({item,object,indefinite,singular}, {unit,definite,singular} ...) are written in the ACCUSATIVE, because the game uses them as objects
  ("Schick mir {item...}" -> "einen Razor-Jäger", "ein Hammerhead-Schlachtschiff", "eine Drohne"; definite: "den/die/das ...").
- So in prose put such a placeholder only where an accusative fits (direct object, after "für"); never after dative prepositions (in, mit, von, bei, aus, zu).
  Rephrase instead: "Upgrade at {building}" -> "Upgrade: {building}"; "can be built in {building}" -> "{building} kann diese Einheit bauen".
- Placeholders without article ({item}, {item,singular}, {item,plural}, {unit}) are the bare name: put them where no article/case ending is needed
  ("Gebäude: {building}", "{amount} x {item}", or after a noun with colon).
- {user} names: never add case endings; genitive -> "von {user}" is not allowed after a placeholder article, use "{user}s" only when it follows the English "'s".

Articles and plurals (name chunks)
- a X -> ein/eine/einen X (accusative); the X -> den/die/das X; the Xs -> die Xs; some Xs -> einige Xs; some X (mass) -> etwas X.
- Adjectives decline: base (menu) form strong nominative ("Schwerer Panzer", "Schweres Schlachtschiff", "Schwere Artillerie"); after ein: einen schweren Panzer,
  ein schweres Schlachtschiff; after den/die/das: den schweren Panzer, das schwere Schlachtschiff; plural: Schwere Panzer, die schweren Panzer, einige schwere Panzer.
- Plural-only nouns (Soldaten, Rekruten): a X -> einen Trupp X. No-plural nouns: Infanterie -> plural Infanterieeinheiten; Artillerie -> plural Artilleriegeschütze.

Names kept in English
- Characters: The Raven (der Raven), The Eel (der Eel), Viper, The Duchess (die Herzogin), Graves Girls, Kai Tana, Jada Bombs, Baron Crashalot, Dirk Digger, Von Helman,
  Beau LeChomp, Kung Fucius, Dan O'Might, Captain Krunsch (Kapitän Krunsch), Dr. Seabolt, Dr. Owari, Nurse Malady (Schwester Malady), Sergeant Cross, Steele, Scarlett, McCann/Mac.
- Places (Cape Pleasant, Tranquility Cove, Port Sylvan, Isla Azul, Pacificor, Lobster Bay...), Sun Storm, Valkyrie, Molten Reef, Battle Blitz, Battle Games, Fleet Week,
  Liberty Bond(s), Black Ops, Lucky Shot, Capsule Suites, Bombing Run, Golden Mermaid, Mastery (Mastery-Marke), Power-Up (Pl. Power-Ups), XP, La Station Militaire,
  Democracy by Warfare; pun quest titles quoting English pop culture (Wrath of the Titans, Law and Order, Let's Make the Deal, Fast and Furious).
- UNIT PROPER NAMES STAY ENGLISH; class word and modifiers are German (see Units). Animal collectibles are translated.
- Internal/dev strings stay English as-is: InvisibleTask, auto_complete, "Invisible Grant ...", "Premade ... LE fight", TEMP, TITLE, HINT, DESCRIPTION, Grant quest...

Combat
- Direct Hit! -> Volltreffer!   Critical Hit! -> Kritischer Treffer!   Critical Kill! -> Kritischer Abschuss!   Glancing Blow! -> Streifschuss!   Miss! -> Daneben!
- Great Target! -> Tolles Ziel!   Fair Target! -> Gutes Ziel!   Poor Target! -> Schwaches Ziel!

Terms
- Empire Points -> Imperiumspunkte (IP); Coins -> Münzen; Cash -> Bargeld; Oil -> Öl; Wood -> Holz; Ore -> Erz; Crops -> Ernte/Feldfrüchte; Energy -> Energie; Element Z -> Element Z
- Battle -> Schlacht / Kampf; Fight -> Kampf; Campaign -> Feldzug; Survival Mode -> Überlebensmodus; World Domination -> Weltherrschaft; Dominance -> Vorherrschaft; Fleet -> Flotte; Retreat -> Rückzug
- Quest -> Mission; Task -> Aufgabe; Neighbor(s) -> Nachbar(n); Ally/Allies -> Verbündeter/Verbündete; Alliance -> Allianz; Dark Alliance -> Dunkle Allianz; Empire -> Imperium
- Upgrade -> Upgrade / aufrüsten; Research -> Forschung / erforschen; Inventory -> Inventar; Speed up -> Beschleunigen; Collect -> Einsammeln (rent: Miete kassieren); Harvest -> Ernten; Unwither -> Wiederbeleben
- Strength -> Stärke; Repair -> Reparieren; Headquarters/HQ -> Hauptquartier (HQ); Level Up! -> Level aufgestiegen!; Victory! -> Sieg!; Defeat -> Niederlage
- Red Hearts -> Rote Herzen; Black Hearts -> Schwarze Herzen; Honor -> Ehre; Infamy -> Schande; Repel invasion -> Invasion abwehren; Pillage -> Plündern; Invade -> Angreifen/Einmarschieren
- Parts -> Teile; Strike Team(s) -> Einsatztrupp(s); Ambush -> Hinterhalt; Mind Control -> Gedankenkontrolle; Crew -> Crew; Staff -> Personal; wave -> Welle
- Titan -> Titan (Pl. Titanen); Titan Plating -> Titanpanzerung; Scrap -> Schrott; Prize Token -> Preismarke; Merit Token -> Verdienstmarke; Mastery Token -> Mastery-Marke
- Deploy -> Einsetzen; Place -> Platzieren; Gather -> Sammeln; Staff (verb) -> Besetzen; Gift -> Geschenk; Request -> Anfordern; Send -> Senden/Schicken; Level -> Level

Units: adjectives (declined) + prefixes + English name + class word, joined with hyphens ("Hammerhead-Schlachtschiff", "Elite-Razor-Jäger",
"Schwerer Panzer", "Guardian-Raketenartillerie", "Schwerer Elite-Panzer"). Class word (gender, plural):
- Battleship -> Schlachtschiff (n, Schlachtschiffe); Carrier -> Flugzeugträger (m, =); Gunboat/Gunship -> Kanonenboot (n, -e); Submarine/Sub -> U-Boot (n, U-Boote);
  Destroyer -> Zerstörer (m, =); Cruiser -> Kreuzer (m, =); Patrol Boat -> Patrouillenboot (n, -e); Boat -> Boot (n, -e); Hovercraft -> Luftkissenboot (n, -e)
- Fighter -> Jäger (m, =); Bomber -> Bomber (m, =); Airship/Copter/Helicopter/Chopper -> Hubschrauber (m, =) (the game's Airship class = helicopters);
  Zeppelin Airship -> Zeppelin-Luftschiff (n, -e); VTOL -> Senkrechtstarter (m, =); Autogyro -> Tragschrauber (m, =); Drone -> Drohne (f, -n); Interceptor -> Abfangjäger (m, =)
- Tank -> Panzer (m, =); Tankette -> Kleinpanzer (m, =); Infantry -> Infanterie (f); Soldiers -> Soldaten (pl); Artillery -> Artillerie (f);
  AFV/APC/IFV -> Schützenpanzer (m, =); Truck -> Lastwagen (m, =); Halftrack -> Halbkettenfahrzeug (n, -e); Commando -> Kommando (n, -s)
- Prefixes (hyphen-joined, never declined): Elite -> Elite-; Super -> Super-; Lightning -> Blitz-; Blazing -> Flammen-; Spec Ops -> Spec-Ops-; Secret Service -> Geheimdienst-;
  Gold/Golden -> Gold-; Platinum -> Platin-; LE -> LE-; Black Ops -> Black-Ops-; Hypersonic -> Hyperschall-; Supersonic -> Überschall-; Stealth -> Tarnkappen-;
  Submarine (as adjective) -> Unterwasser-
- Adjectives (declined): Advanced -> Verbessert-; Heavy -> Schwer-; Light -> Leicht-; Vintage -> Historisch-; Armored/Ironclad -> Gepanzert-
- Noun modifiers join the class word: Rocket/Missile -> Raketen-, Torpedo -> Torpedo-, Cannon -> Kanonen-, Field -> Feld-, Howitzer -> Haubitzen-,
  Assault/Strike/Attack -> Angriffs-, Recon -> Aufklärungs- ("Raketenartillerie", "Guardian-Raketenartillerie", "Angriffshubschrauber").
- Fixed: Cadet Soldiers -> Kadettensoldaten; Grunt Soldiers -> Rekruten; Bazooka Soldiers -> Bazookasoldaten; Mechanized Soldiers -> Mechanisierte Soldaten;
  Rocket Soldiers -> Raketensoldaten; Field Artillery -> Feldartillerie; Cannon Artillery -> Kanonenartillerie; Heavy Artillery -> Schwere Artillerie;
  Howitzer Artillery -> Haubitzenartillerie; Supercarrier -> Superflugzeugträger; Super Dimensional Carrier -> Superdimensionaler Flugzeugträger;
  Hospital Ship -> Lazarettschiff; Dragon Boat -> Drachenboot; Main Battle Tank -> Kampfpanzer; Strike Battleship -> Angriffsschlachtschiff (Assault Battleship too)

Buildings (fixed)
- Barracks -> Kaserne; Hangar -> Hangar; Shipyard -> Werft; Experimental X -> Experimentelle(r/s) X; Research Lab -> Forschungslabor (Heeres- / Marine- / Luftwaffenforschungslabor);
  Farm -> Farm; Ore Mine -> Erzmine; Oil Well -> Ölquelle; Lumber Mill -> Sägewerk; Market -> Markt; Parliament -> Parlament; Government Building -> Regierungsgebäude;
  Treasury -> Schatzamt; Mint -> Münzprägeanstalt; Defense Tower -> Verteidigungsturm; Power-Up Factory -> Power-Up-Fabrik; Depot -> Depot (Luft- / Marine- / Heeresdepot);
  Strike Team HQ -> Einsatztrupp-HQ; Espionage HQ -> Spionage-HQ; Prison Camp -> Gefangenenlager; Neighborhood -> Wohnviertel (Block -> Block);
  Energy Cradle -> Energiewiege; Element Z Collider -> Element-Z-Beschleuniger; Treasure Vault -> Schatzkammer; World Parliament -> Weltparlament;
  Surveillance Tower -> Überwachungsturm; Watchtower -> Wachturm
- Houses: Island Hut -> Inselhütte; Stilt House -> Pfahlhaus; Bungalow -> Bungalow; Cottage -> Cottage; Brick House -> Backsteinhaus; Executive Mansion -> Präsidentenvilla

Power-Ups (fixed)
- Field Repairs -> Feldreparatur; Explosive Ammo -> Sprengmunition; Power Drain -> Energieentzug; Air Strike -> Luftangriff; Missile Attack -> Raketenangriff;
  Hunker Down -> Eingraben; Accuracy -> Präzision; Evasion -> Ausweichen; Power Burst -> Kraftschub; Tactical Nuke -> Taktische Atombombe; Nuke -> Atombombe;
  Acid Blast -> Säureexplosion; Poison Gas -> Giftgas; Target Jammer -> Zielstörer; EMP -> EMP; Blazing Ammo -> Brandmunition; Shrapnel Blast -> Schrapnellexplosion

More fixed names (decided in chunks 000-007)
- Bounty Center -> Kopfgeldzentrum; Super Ore Mine -> Super-Erzmine; Grand Citadel -> Große Zitadelle; Intelligence Bureau -> Nachrichtenamt;
  Turkmen Assembly -> Turkmenische Versammlung; Cyber Warfare Facility -> Cyberkriegszentrum; Farm Camp -> Farmlager; Commando Assault Yard -> Kommando-Angriffsgelände;
  Amity Naval Station -> Amity-Marinestation; Dog Park -> Hundepark; Drone Command Center -> Drohnen-Kommandozentrale; VR Training Simulator -> VR-Trainingssimulator;
  Amity Lighthouse -> Amity-Leuchtturm; Lighthouse -> Leuchtturm; High Altitude Magnetic Snare -> Magnetische Höhenfalle; Black Market -> Schwarzmarkt; Titan Lab -> Titanlabor;
  Missile Launch Station -> Raketenstartstation; World Embassy -> Weltbotschaft; Element Z Refinery -> Element-Z-Raffinerie; Element Z Regenerator -> Element-Z-Regenerator;
  Pyrovoltaic Harness -> Pyrovoltaisches Geschirr; Kite Park -> Drachenpark; Military March -> Militärmarsch; Army Boxing Gym -> Heeres-Boxhalle;
  Naval Officers' Club -> Marineoffiziersclub; Fluxatron -> Fluxatron; Mastery Exchange -> Mastery-Börse; Merit Exchange -> Verdienstbörse; Prize Machine -> Preismaschine;
  Treasure Vault keys -> Tresorschlüssel; Bronze/Silver/Gold/Platinum Vault -> Bronze-/Silber-/Gold-/Platintresor; War Chest -> Kriegskiste; Capture Points -> Gefangenenpunkte;
  Golden Villain Unit -> Gold-Schurkeneinheit; Defense Force / Attack Force -> Verteidigungsmacht / Angriffsmacht; Dominance Rank -> Vorherrschaftsrang;
  Allied Monetary Fund -> Alliierter Währungsfonds (AMF); Cyclodynamic Swarm -> Zyklodynamischer Schwarm; Battle Games Bowl -> Battle-Games-Pokal
- Characters speak in character: Bella-Jeane LeChomp and Beau rustic ("hab", "nich'", "'ne"); Baron Jeudi (voodoo) drops endings ("is'", "nich'");
  A'amakualenalena broken German in third person; Viper malapropisms ("unbesiegbarlich"); The Duchess light accent ("zo", "zehr"); The Raven quotes Hamlet (Schlegel).
- Team: Scarlett/Cross/Dealio/Mac use "du" with each other and with the player.
- Series titles: Red Rampage -> Rote Raserei; Assault Assortment -> Angriffssortiment; Heavy Hardware -> Schweres Gerät; Ordinance Outrage -> Munitionswut;
  Dangerous Deployment -> Gefährlicher Einsatz; Mighty Minis -> Machtvolle Minis; Black Forest Jubilee -> Schwarzwald-Jubiläum; Dragon Week -> Drachenwoche.
- Heights in villain profiles converted to metric ("Größe: 1,65 m").
- More series: Blue Barrage -> Blaues Sperrfeuer; Blue Dawn -> Blaue Morgendämmerung; Blazing Inferno -> Flammendes Inferno; Sovereign Sentinels -> Souveräne Wächter;
  Assailant Ambush -> Hinterhalt der Angreifer; Furious Five -> Die wütenden Fünf; White Sabres -> Weiße Säbel; Veteran Warriors -> Veteranenkrieger;
  Menacing Mercenaries -> Bedrohliche Söldner; Fierce Fighters -> Wilde Kämpfer; Combat Companions -> Kampfgefährten; "X 1 of 3" -> "X 1 von 3".
- Fissile Mission -> Mission Kernspaltung; Crimson Hand Battalion -> Crimson-Hand-Bataillon; Vertex Marine -> Vertex-Marine; Super Blue units -> Super-Blue-Einheiten.
- Late name/prose decisions (chunks 063-070): Union/Confederate = Unions-/Konföderierten-; Half-Track = Halbketten-; nationality prefixes translated (Britische Gurkha-Infanterie, Chinesische VBA-Infanterie, Französische Legionärsinfanterie, Deutsche KSK-Infanterie, Türkische Infanterie); Spidermech = Spinnenmech; Mule Robot = MULE-Roboter; Tesla Coil = Teslaspule; Army Quarters = Heeresquartier; Squash Festival = Kürbisfest; Commando Yard = Kommando-Angriffsgelände; limited edition units = Einheiten in limitierter Auflage; Prize Tokens = Preismarken; Cooldown = Abklingzeit; UI tooltips "Click to X" = "Klick, um X zu ..." / "Klick zum ..."; am/pm = vorm./nachm.
- Placeholders after dative prepositions are reworded ("... zu übernehmen. Gebäude: {item,singular}.").
