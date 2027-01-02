# Dutch glossary (game texts)

Used by tools/i18n.py translation passes. Keep every chunk consistent with this list.

Style
- Player is addressed with "je/jij" (Bouw, Verzamel, Vecht, Win); the player is "Commandant" ("Sir" -> "Commandant").
- Short buttons / UI labels: bare imperative or noun ("Kopen", "Verzenden", "Verzamelen", "Onderdelen sturen").
- Mac is colloquial ("Boss" -> "baas"). Villains use "je" and mock (insults ok).
- Natural Dutch word order; no word-for-word calques. Use real Dutch where it exists, English loanwords only where Dutch gamers use them (XP, Power-Up, drone).
- Keep {placeholders}, <tags>, \n exactly. Dutch has no case endings, so placeholders can stand anywhere.
- Gender tokens {x,fem}/{x,masc}: Dutch pronouns differ (hij/zij), use them as in English.

Articles and plurals (name chunks)
- a X -> een X; the X -> de/het X (by noun gender); the Xs / some Xs -> de Xs / enkele Xs; some X (mass) -> wat X.
- Adjectives: -e after "de" words and after "het" (het zware slagschip); no -e on a het-word without article (een zwaar slagschip).

Names kept in English
- Characters: The Raven (de Raven), The Eel (de Eel), Viper, The Duchess (de Hertogin), Graves Girls, Kai Tana, Jada Bombs, Baron Crashalot, Dirk Digger, Von Helman,
  Beau LeChomp, Kung Fucius, Dan O'Might, Captain Krunsch (Kapitein Krunsch), Dr. Seabolt, Dr. Owari, Nurse Malady (Zuster Malady), Sergeant Cross (Sergeant Cross), Steele, Scarlett, McCann/Mac.
- Places (Cape Pleasant, Tranquility Cove, Port Sylvan, Isla Azul, Pacificor, Lobster Bay...), Sun Storm, Valkyrie, Molten Reef, Battle Blitz, Battle Games, Fleet Week,
  Liberty Bond(s), Black Ops, Lucky Shot, Capsule Suites, Bombing Run, Mastery (Mastery-munt), Power-Up (mv. Power-Ups), XP, La Station Militaire.
- UNIT PROPER NAMES STAY ENGLISH; class word and modifiers are Dutch (see Units). Animal collectibles are translated.
- Internal/dev strings stay English as-is: InvisibleTask, auto_complete, "Invisible Grant ...", "Premade ... LE fight", TEMP, TITLE, HINT, DESCRIPTION, Grant quest...

Combat
- Direct Hit! -> Voltreffer!   Critical Hit! -> Kritieke treffer!   Critical Kill! -> Kritieke kill!   Glancing Blow! -> Schampschot!   Miss! -> Mis!
- Great Target! -> Geweldig doelwit!   Fair Target! -> Redelijk doelwit!   Poor Target! -> Zwak doelwit!

Terms
- Empire Points -> Rijkspunten (RP); Coins -> Munten; Cash -> Contanten; Oil -> Olie; Wood -> Hout; Ore -> Erts; Crops -> Gewassen; Energy -> Energie; Element Z -> Element Z
- Battle -> Gevecht / Slag; Fight -> Gevecht; Campaign -> Veldtocht; Survival Mode -> Overlevingsmodus; World Domination -> Wereldheerschappij; Dominance -> Overheersing; Fleet -> Vloot; Retreat -> Terugtrekken
- Quest -> Missie; Task -> Taak; Neighbor(s) -> Buur/Buren; Ally/Allies -> Bondgenoot/Bondgenoten; Alliance -> Alliantie; Dark Alliance -> Duistere Alliantie (DA); Empire -> Rijk
- Upgrade -> Upgraden / Upgrade; Research -> Onderzoek; Inventory -> Inventaris; Speed up -> Versnellen; Collect -> Verzamelen (rent: Huur innen); Harvest -> Oogsten; Unwither -> Herstellen
- Strength -> Kracht; Repair -> Repareren; Headquarters/HQ -> Hoofdkwartier (HK); Level Up! -> Level omhoog!; Victory! -> Overwinning!; Defeat -> Nederlaag
- Red Hearts -> Rode harten; Black Hearts -> Zwarte harten; Honor -> Eer; Infamy -> Schande; Repel invasion -> Invasie afslaan; Pillage -> Plunderen; Invade -> Binnenvallen
- Parts -> onderdelen; Strike Team(s) -> Stoottroep(en); Ambush -> Hinderlaag; Mind Control -> Hersenspoeling; Crew -> bemanning; Staff -> personeel; wave -> golf
- Titan -> Titan; Titan Plating -> Titanbepantsering; Scrap -> Schroot; Prize Token -> Prijsmunt; Merit Token -> Verdienstemunt; Mastery Token -> Mastery-munt
- Deploy -> Inzetten; Place -> Plaatsen; Gather -> Verzamelen; Staff (verb) -> Bemannen; Gift -> Cadeau; Request -> Vragen; Send -> Sturen; Level -> Level

Units: modifiers + English name + class word. With a proper name the class word is joined with a hyphen and lower case ("Hammerhead-slagschip", "Elite Razor-jager");
without a name, Title Case words ("Zware Tank", "Geavanceerd Slagschip"). Class word (gender, plural):
- Battleship -> Slagschip (het, slagschepen); Carrier -> Vliegdekschip (het, vliegdekschepen); Gunboat/Gunship -> Kanonneerboot (de, kanonneerboten);
  Submarine/Sub -> Onderzeeër (de, onderzeeërs); Destroyer -> Torpedobootjager (de, -s); Cruiser -> Kruiser (de, -s); Patrol Boat -> Patrouilleboot (de, -boten);
  Boat -> Boot (de, boten); Hovercraft -> Hovercraft (de, -s)
- Fighter -> Jager (de, jagers); Bomber -> Bommenwerper (de, -s); Airship/Copter/Helicopter/Chopper -> Helikopter (de, -s) (the game's Airship class = helicopters);
  Zeppelin Airship -> Zeppelin-luchtschip (het, -luchtschepen); VTOL -> VTOL-toestel (het, -toestellen); Autogyro -> Autogiro (de, -'s); Drone -> Drone (de, -s); Interceptor -> Onderschepper (de, -s)
- Tank -> Tank (de, tanks); Tankette -> Tankette (de, -s); Infantry -> Infanterie (de, no plural); Soldiers -> Soldaten (pl); Artillery -> Artillerie (de, no plural);
  AFV/APC/IFV -> Pantservoertuig (het, -en); Truck -> Vrachtwagen (de, -s); Halftrack -> Halfrupsvoertuig (het, -en); Commando -> Commando (de, -'s)
- Modifiers: Elite -> Elite; Super -> Super; Lightning -> Bliksem; Blazing -> Vurig(e); Spec Ops -> Spec Ops (Dutch gamer term); Secret Service -> Geheime Dienst;
  Gold/Golden -> Gouden; Platinum -> Platina; LE -> LE; Advanced -> Geavanceerd(e); Heavy -> Zwaar/Zware; Light -> Licht(e); Vintage -> Klassiek(e);
  Stealth -> Stealth (the real Dutch term: stealthjager); Hypersonic -> Hypersoon/Hypersone; Supersonic -> Supersoon/Supersone; Armored/Ironclad -> Gepantserd(e);
  Submarine (as adjective) -> Onderzees(e)
- Noun modifiers join the class word: Rocket -> Raket-, Missile -> Raket-, Torpedo -> Torpedo-, Cannon -> Kanon-, Field -> Veld-, Howitzer -> Houwitser-,
  Assault/Strike/Attack -> Aanvals-, Recon -> Verkennings- ("Raketartillerie", "Guardian-raketartillerie", "Aanvalshelikopter").
- Fixed: Cadet Soldiers -> Cadet-soldaten; Grunt Soldiers -> Rekruten; Bazooka Soldiers -> Bazookasoldaten; Mechanized Soldiers -> Gemechaniseerde Soldaten;
  Rocket Soldiers -> Raketsoldaten; Field Artillery -> Veldartillerie; Cannon Artillery -> Kanonartillerie; Heavy Artillery -> Zware Artillerie;
  Howitzer Artillery -> Houwitserartillerie; Armored Tank -> Gepantserde Tank; Ironclad Gunboat -> Gepantserde Kanonneerboot; Supercarrier -> Supervliegdekschip;
  Super Dimensional Carrier -> Superdimensionaal Vliegdekschip; Hospital Ship -> Hospitaalschip; Dragon Boat -> Drakenboot; Main Battle Tank -> Gevechtstank

Buildings (fixed)
- Barracks -> Kazerne; Hangar -> Hangar; Shipyard -> Scheepswerf; Experimental X -> Experimentele X; Research Lab -> Onderzoekslab (Landmacht- / Marine- / Luchtmachtonderzoekslab);
  Farm -> Boerderij; Ore Mine -> Ertsmijn; Oil Well -> Oliebron; Lumber Mill -> Houtzagerij; Market -> Markt; Parliament -> Parlement; Government Building -> Regeringsgebouw;
  Treasury -> Schatkist; Mint -> Munthuis; Defense Tower -> Verdedigingstoren; Power-Up Factory -> Power-Up-fabriek; Depot -> Depot (Air/Naval/Army Depot -> Lucht- / Marine- / Legerdepot);
  Strike Team HQ -> Stoottroep-HK; Espionage HQ -> Spionage-HK; Prison Camp -> Gevangenkamp; Neighborhood -> Woonwijk (Block -> Blok);
  Energy Cradle -> Energiewieg; Element Z Collider -> Element Z-versneller; Treasure Vault -> Schatkamer; World Parliament -> Wereldparlement; Surveillance Tower -> Observatietoren; Watchtower -> Wachttoren
- Houses: Island Hut -> Eilandhut; Stilt House -> Paalwoning; Bungalow -> Bungalow; Cottage -> Cottage; Brick House -> Bakstenen Huis; Executive Mansion -> Presidentieel Landhuis

Power-Ups (fixed)
- Field Repairs -> Veldreparatie; Explosive Ammo -> Explosieve Munitie; Power Drain -> Krachtafvoer; Air Strike -> Luchtaanval; Missile Attack -> Raketaanval;
  Hunker Down -> Ingraven; Accuracy -> Precisie; Evasion -> Ontwijking; Power Burst -> Krachtstoot; Tactical Nuke -> Tactische Kernbom; Nuke -> Kernbom; Acid Blast -> Zuurexplosie;
  Poison Gas -> Gifgas; Target Jammer -> Doelstoorder; EMP -> EMP; Blazing Ammo -> Brandmunitie; Shrapnel Blast -> Granaatscherven

More fixed names
- Bounty Center -> Premiejagerscentrum; Super Ore Mine -> Super-ertsmijn; Grand Citadel -> Grote Citadel; Intelligence Bureau -> Inlichtingenbureau;
  Turkmen Assembly -> Turkmeense Vergadering; Cyber Warfare Facility -> Cyberoorlogscentrum; Farm Camp -> Boerderijkamp; Commando Assault Yard -> Commando-aanvalsterrein;
  Amity Naval Station -> Amity-marinebasis; Dog Park -> Hondenpark; Drone Command Center -> Drone-commandocentrum; VR Training Simulator -> VR-trainingssimulator;
  Amity Lighthouse -> Amity-vuurtoren; Lighthouse -> Vuurtoren; High Altitude Magnetic Snare -> Magnetische Hoogtestrik; Black Market -> Zwarte Markt; Titan Lab -> Titanlab;
  Missile Launch Station -> Raketlanceerstation; World Embassy -> Wereldambassade; Element Z Refinery -> Element Z-raffinaderij; Element Z Regenerator -> Element Z-regenerator;
  Heavenly Ruler's Palace -> Paleis van de Hemelse Heerser; Defense Force -> Verdedigingsmacht; Attack Force -> Aanvalsmacht; Golden Villain Unit -> Gouden Schurkeneenheid;
  Capture Points -> Veroveringspunten; Rose Garden -> Rozentuin; Pyrovoltaic Harness -> Pyrovoltaïsch Harnas
- Quest-series titles are translated, sentence case (as used in the texts): Furious Five -> Furieuze vijf, Sovereign Sentinels -> Soevereine wachters,
  Dangerous Deployment -> Gevaarlijke inzet, Assailant Ambush -> Hinderlaag van aanvallers, Ordinance Outrage -> Munitiewoede, Fierce Fighters -> Felle vechters,
  Combat Companions -> Strijdmakkers, Veteran Warriors -> Veteranenstrijders, Menacing Mercenaries -> Dreigende huurlingen, Red Rampage -> Rode razernij,
  Blue Barrage -> Blauw spervuur, Blazing Inferno -> Laaiend inferno, White Sabres -> Witte sabels, Assault Assortment -> Aanvalsassortiment,
  Heavy Hardware -> Zwaar materieel, Mighty Minis -> Machtige mini's; "X 1 of 3" -> "X 1 van 3".
- Prose-pass decisions (chunks 024-070): Democracy by Warfare stays English (terrorist group name); Treasure Vault -> Schatkamer (Treasury -> Schatkist);
  Strike Battleship -> Stootslagschip (Assault Battleship -> Aanvalsslagschip); Lightning X units -> "Bliksem X" (no hyphen), Blazing X -> "Vurige X";
  VTOL units -> "X VTOL-toestel"; Strike Team HQ -> Stoottroepen-HK; Domestic / Civic / Defense Advisor -> binnenlands adviseur / burgeradviseur / defensieadviseur;
  Government Building -> Regeringsgebouw; Treasury Building -> Schatkist-gebouw; Mechanized Soldier -> Gemechaniseerde Soldaat; Squash Festival -> Pompoenfestival;
  Spider Mech -> Spidermech; Golden Mermaid (Casino) stays English; pun quest titles that quote English pop culture (Wrath of the Titans, Law and Order,
  Let's Make the Deal, Fast and Furious) stay English; months lowercase (januari...).
