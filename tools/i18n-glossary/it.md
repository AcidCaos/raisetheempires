# Italian glossary (game texts)

Used by tools/i18n.py translation passes. Keep every chunk consistent with this list.

Style
- Standard Italian, "tu" form for the player (imperative: Costruisci, Raccogli, Combatti, Vinci), the player is "Comandante" (Scarlett/Sarah may say "Signore" for "Sir").
- Mac speaks colloquially ("Boss" -> "capo"). Villains are informal and mocking (insults ok).
- Short UI labels: sentence case ("Invia pezzo"). Natural game Italian, no word-for-word calques.
- Gendered player tokens: generic masculine for {x,name}; fem variants get feminine agreement (it_put.py {{A:o|a}}).
- Keep {placeholders}, <tags>, \n exactly.

Names kept in English
- Characters: The Raven (il Raven), The Eel (l'Eel), Viper, The Duchess -> la Duchessa, Graves Girls, Kai Tana, Jada Bombs, Baron Crashalot -> Barone Crashalot, Dirk Digger, Von Helman,
  Beau LeChomp, Kung Fucius, Dan O'Might, Krunsch (Capitano Krunsch), Dr. Seabolt (il Dr. Seabolt), Dr. Owari (la Dott.ssa Owari), Nurse Malady -> Infermiera Malady,
  Sergeant Cross -> Sergente Cross, Steele, Scarlett, McCann/Mac.
- Places (Cape Pleasant, Tranquility Cove, Port Sylvan, Isla Azul, Pacificor, Lobster Bay...), Sun Storm, Valkyrie (Arma Valkyrie), Molten Reef, Battle Blitz, Battle Games, Fleet Week,
  Liberty Bond(s), Black Ops, Lucky Shot (Lotteria Lucky Shot), Capsule Suites, Mastery (Gettone Mastery), Power-Up (pl. Power-Up), XP (PE no: keep XP).
- UNIT PROPER NAMES STAY ENGLISH; only the class word and modifiers are Italian (see Units). Animal collectibles are translated.
- Internal/dev strings stay English as-is: InvisibleTask, auto_complete, "Invisible Grant ...", "Premade ... LE fight", TEMP, TITLE, HINT, DESCRIPTION, Grant quest...

Combat
- Direct Hit! -> Colpo diretto!   Critical Hit! -> Colpo critico!   Critical Kill! -> Uccisione critica!   Glancing Blow! -> Colpo di striscio!   Miss! -> Mancato!
- Great Target! -> Ottimo bersaglio!   Fair Target! -> Bersaglio discreto!   Poor Target! -> Bersaglio scarso!

Terms
- Empire Points -> Punti Impero (PI); Coins -> Monete; Cash -> Contanti; Oil -> Petrolio; Wood -> Legname; Ore -> Minerale; Crops -> Raccolti; Energy -> Energia; Element Z -> Elemento Z
- Battle -> Battaglia; Fight -> Combattimento; Campaign -> Campagna; Survival Mode -> Modalità Sopravvivenza; World Domination -> Dominazione Mondiale; Dominance -> Dominio; Fleet -> Flotta; Retreat -> Ritirata
- Quest -> Missione; Task -> Compito; Neighbor(s) -> Vicino/i; Ally/Allies -> Alleato/i; Alliance -> Alleanza; Dark Alliance -> Alleanza Oscura (AO); Empire -> Impero
- Upgrade -> Potenziare/Potenziamento; Research -> Ricerca; Inventory -> Inventario; Speed up -> Accelerare; Collect -> Raccogliere (rent: Riscuotere l'affitto); Harvest -> Raccogliere; Unwither -> Rinvigorire
- Strength -> Forza; Repair -> Riparare; Headquarters/HQ -> Quartier Generale (QG); Level Up! -> Sei salito di livello!; Victory! -> Vittoria!; Defeat -> Sconfitta
- Red Hearts -> Cuori Rossi; Black Hearts -> Cuori Neri; Honor -> Onore; Infamy -> Infamia; Repel invasion -> Respingi l'invasione; Pillage -> Saccheggiare; Invade -> Invadere
- Parts -> pezzi; Strike Team(s) -> Squadra/e d'Assalto; Ambush -> Imboscata; Mind Control -> Controllo Mentale; Crew -> equipaggio; Staff -> personale; wave -> ondata
- Titan -> Titano; Titan Plating -> Corazza di Titano; Scrap -> Rottami; Prize Token -> Gettone Premio; Merit Token -> Gettone Merito; Mastery Token -> Gettone Mastery; EP -> PI
- Deploy -> Schierare; Place -> Posiziona; Gather -> Raccogli; Staff (verb) -> Assumi personale

Units: class word first, English name, then modifiers ("Corazzata Hammerhead d'Élite")
- Battleship -> Corazzata (f); Carrier -> Portaerei (f, pl same); Gunboat/Gunship -> Cannoniera (f); Submarine/Sub -> Sottomarino (m); Destroyer -> Cacciatorpediniere (m, pl same);
  Cruiser -> Incrociatore (m); Patrol Boat -> Motovedetta (f); Boat -> Motoscafo (m); Hovercraft -> Hovercraft (m)
- Fighter -> Caccia (m, pl same); Bomber -> Bombardiere (m); Airship/Copter/Helicopter/Chopper -> Elicottero (m); VTOL (m); Autogyro -> Autogiro (m); Drone -> Drone (m, pl Droni)
- Tank -> Carro Armato (m, pl Carri Armati); Tankette -> Carro Veloce (m); Infantry -> Fanteria (f); Soldiers -> Soldati (m pl); Artillery -> Artiglieria (f); AFV/APC/IFV kept (m);
  Truck -> Camion (m, pl same); Halftrack -> Semicingolato (m); Interceptor -> Intercettore (m); Commando -> Commando (m, pl same)
- Modifiers: Elite -> d'Élite; Super X -> Super X; Lightning -> Fulmine; Blazing -> Fiammeggiante/i; Spec Ops -> delle Forze Speciali; Secret Service -> dei Servizi Segreti;
  Gold/Golden -> d'Oro; Platinum -> di Platino; LE -> LE; Advanced -> Avanzato/a; Heavy -> Pesante; Light -> Leggero/a; Vintage -> d'Epoca; Stealth -> Furtivo/a;
  Assault -> d'Assalto; Strike/Attack -> d'Attacco; Rocket -> Lanciarazzi; Recon -> da Ricognizione; Missile -> Lanciamissili; Hypersonic -> Ipersonico/a; Supersonic -> Supersonico/a
- Fixed: Cadet Soldiers -> Soldati Cadetti; Grunt Soldiers -> Soldati Semplici; Bazooka Soldiers -> Soldati Bazooka; Mechanized Soldiers -> Soldati Meccanizzati; Rocket Soldiers -> Soldati Lanciarazzi;
  Field Artillery -> Artiglieria da Campagna; Cannon Artillery -> Artiglieria a Cannone; Heavy Artillery -> Artiglieria Pesante; Howitzer Artillery -> Artiglieria a Obice; Armored Tank -> Carro Armato Corazzato;
  Ironclad Gunboat -> Cannoniera Corazzata; Supercarrier -> Superportaerei; Super Dimensional Carrier -> Portaerei Superdimensionale; Hospital Ship -> Nave Ospedale; Dragon Boat -> Motoscafo Dragon

Buildings (fixed)
- Barracks -> Caserma; Hangar -> Hangar; Shipyard -> Cantiere Navale; Experimental X -> X Sperimentale; Research Lab -> Laboratorio di Ricerca (Army/Navy/Air Force: dell'Esercito/della Marina/dell'Aeronautica);
  Farm -> Fattoria; Ore Mine -> Miniera; Oil Well -> Pozzo di Petrolio; Lumber Mill -> Segheria; Market -> Mercato; Parliament -> Parlamento; Government Building -> Edificio Governativo;
  Treasury -> Tesoreria; Mint -> Zecca; Defense Tower -> Torre di Difesa; Power-Up Factory -> Fabbrica di Power-Up; Depot -> Deposito (Air/Naval/Army Depot -> Deposito Aereo/Navale/dell'Esercito);
  Strike Team HQ -> Quartier Generale delle Squadre d'Assalto; Espionage HQ -> Quartier Generale dello Spionaggio; Prison Camp -> Campo di Prigionia; Neighborhood -> Quartiere (Block -> Isolato);
  Energy Cradle -> Culla dell'Energia; Element Z Collider -> Collisore di Elemento Z; Treasure Vault -> Caveau del Tesoro; World Parliament -> Parlamento Mondiale; Surveillance Tower -> Torre di Sorveglianza
- Houses: Island Hut -> Capanna Isolana; Stilt House -> Palafitta; Bungalow -> Bungalow; Cottage -> Villetta; Brick House -> Casa di Mattoni; Executive Mansion -> Residenza Presidenziale

Power-Ups (fixed)
- Field Repairs -> Riparazioni sul Campo; Explosive Ammo -> Munizioni Esplosive; Power Drain -> Prosciugamento; Air Strike -> Attacco Aereo; Missile Attack -> Attacco Missilistico;
  Hunker Down -> Trincerarsi; Accuracy -> Precisione; Evasion -> Evasione; Power Burst -> Scarica di Potenza; Tactical Nuke -> Atomica Tattica; Nuke -> Atomica; Acid Blast -> Esplosione Acida;
  Poison Gas -> Gas Velenoso; Target Jammer -> Disturbatore di Bersaglio; EMP -> IEM; Blazing Ammo -> Munizioni Fiammeggianti; Shrapnel Blast -> Esplosione di Schegge

More fixed names
- Bounty Center -> Centro Taglie; Super Ore Mine -> Super Miniera; Grand Citadel -> Grande Cittadella; Intelligence Bureau -> Ufficio d'Intelligence;
  Turkmen Assembly -> Assemblea Turkmena; Cyber Warfare Facility -> Centro di Guerra Cibernetica; La Station Militaire (kept); Farm Camp -> Campo Agricolo;
  Commando Assault Yard -> Base d'Assalto dei Commando; Amity Naval Station -> Stazione Navale Amity; Dog Park -> Area Cani; Drone Command Center -> Centro di Comando Droni;
  VR Training Simulator -> Simulatore di Addestramento VR; Pyrovoltaic Harness -> Imbracatura Pirovoltaica; Amity Lighthouse -> Faro Amity; Lighthouse -> Faro;
  High Altitude Magnetic Snare -> Trappola Magnetica d'Alta Quota; Black Market -> Mercato Nero; Titan Lab -> Laboratorio Titano; Missile Launch Station -> Stazione di Lancio Missili;
  World Embassy -> Ambasciata Mondiale; Element Z Refinery -> Raffineria di Elemento Z; Element Z Regenerator -> Rigeneratore di Elemento Z; Heavenly Ruler's Palace -> Palazzo del Sovrano Celeste;
  Defense Force -> Forza di Difesa; Attack Force -> Forza d'Attacco; Golden Villain Unit -> Unità d'Oro del Cattivo; Capture Points -> Punti Cattura; Rose Garden -> Roseto
- Quest-series titles are translated (Furious Five -> Cinque Furiosi, Sovereign Sentinels -> Sentinelle Sovrane, Dangerous Deployment -> Schieramento Pericoloso,
  Assailant Ambush -> Imboscata dell'Aggressore, Ordinance Outrage -> Furia d'Artiglieria, Fierce Fighters -> Combattenti Feroci, Combat Companions -> Compagni di Battaglia,
  Veteran Warriors -> Guerrieri Veterani, Menacing Mercenaries -> Mercenari Minacciosi, Red Rampage -> Furia Rossa); "X 1 of 3" -> "X 1 di 3".
- Recheck 2026-12-25: Allied Monetary Fund -> Fondo Monetario Alleato; Naval Strike Missile -> Missile d'Attacco Navale (all forms); Elite Fleet Week -> Fleet Week d'Élite.
