# French glossary (game texts)

Used by tools/i18n.py translation passes. Keep every chunk consistent with this list. Translate from the ENGLISH src.

Style
- Standard French, "vous" form for the player (imperative: Construisez, Récoltez, Combattez, Gagnez), the player is "Commandant" (Scarlett/Sarah may say "Monsieur" for "Sir").
- Mac speaks colloquially and says "patron" for "Boss" (he still uses vous). Villains tutoient the player ("tu") and mock; insults ok.
- Short UI labels: sentence case ("Envoyer la pièce" style), infinitive for buttons ("Acheter", "Envoyer"), imperative vous for quest tasks ("Récoltez 10 Fraises").
- Typography (game fonts): straight quotes " and straight apostrophe ' only (no « », no ’), write "oe" not the oe ligature (coeur, oeuvre),
  NO space before ! ? ; : (avoids a lone "!" on a new line in the game's text boxes) -> "Victoire!", "Nom: X".
  Use " - " (spaced hyphen) instead of dashes. Numbers: 1 000 -> keep the English digits/commas as in the source when they are game values; percentages "10 %" -> "10%".
- Gendered player tokens: generic masculine for {x,name}; fem variants get feminine agreement (fr_put.py {{A:masc|fem}}).
- Keep {placeholders}, <tags>, \n exactly. Name placeholders ({item}, {gift}, {user}...) never directly after "de"/"à" contractions that would need du/au:
  write "de {item}" only when the value has no article; prefer "{item} :"-free rewording like "Objet reçu: {item}".

Names kept in English
- Characters: The Raven -> le Raven (du Raven, au Raven), The Eel -> l'Eel, Viper, The Duchess -> la Duchesse, Graves Girls -> les Graves Girls, Kai Tana, Jada Bombs,
  Baron Crashalot -> le Baron Crashalot, Dirk Digger, Von Helman, Beau LeChomp, Kung Fucius, Dan O'Might, Krunsch (Capitaine Krunsch), Dr. Seabolt (le Dr Seabolt),
  Dr. Owari (la Dre Owari), Nurse Malady -> l'Infirmière Malady, Sergeant Cross -> le Sergent Cross, Steele, Scarlett, McCann/Mac.
- Places (Cape Pleasant, Tranquility Cove, Port Sylvan, Isla Azul, Pacificor, Lobster Bay...), Sun Storm (le Sun Storm), Valkyrie (l'arme Valkyrie), Molten Reef, Battle Blitz,
  Battle Games, Fleet Week, Liberty Bond(s), Black Ops, Lucky Shot (Tombola Lucky Shot), Capsule Suites, Golden Mermaid, Mastery (Jeton Mastery), Power-Up (pl. Power-Ups), XP.
- UNIT PROPER NAMES STAY ENGLISH; only the class word and modifiers are French (see Units). Animal collectibles are translated.
- Internal/dev strings stay English as-is: InvisibleTask, auto_complete, "Invisible Grant ...", "Premade ... LE fight", TEMP, TITLE, HINT, DESCRIPTION, Grant quest...

Combat
- Direct Hit! -> Coup direct!   Critical Hit! -> Coup critique!   Critical Kill! -> Élimination critique!   Glancing Blow! -> Coup effleuré!   Miss! -> Raté!
- Great Target! -> Excellente cible!   Fair Target! -> Cible correcte!   Poor Target! -> Cible médiocre!

Terms
- Empire Points -> Points d'Empire (PE); Coins -> Pièces; Cash -> Argent; Oil -> Pétrole; Wood -> Bois; Ore -> Minerai; Crops -> Récoltes; Energy -> Énergie; Element Z -> Élément Z
- Battle -> Bataille; Fight -> Combat; Campaign -> Campagne; Survival Mode -> Mode Survie; World Domination -> Domination Mondiale; Dominance -> Suprématie; Fleet -> Flotte; Retreat -> Retraite
- Quest -> Mission; Task -> Tâche; Neighbor(s) -> Voisin(s); Ally/Allies -> Allié(s); Alliance -> Alliance; Dark Alliance -> Alliance Obscure; Empire -> Empire
- Upgrade -> Améliorer/Amélioration; Research -> Recherche; Inventory -> Inventaire; Speed up -> Accélérer; Collect -> Récupérer (rent: Percevoir le loyer); Harvest -> Récolter; Unwither -> Revitaliser
- Strength -> Puissance; Repair -> Réparer; Headquarters/HQ -> Quartier Général (QG); Level Up! -> Niveau supérieur!; Victory! -> Victoire!; Defeat -> Défaite
- Red Hearts -> Coeurs Rouges; Black Hearts -> Coeurs Noirs; Honor -> Honneur; Infamy -> Infamie; Repel invasion -> Repousser l'invasion; Pillage -> Piller; Invade -> Envahir
- Parts -> Composants (Coins are Pièces); Strike Team(s) -> Escouade(s) d'Assaut; Ambush -> Embuscade; Mind Control -> Contrôle Mental; Total Ambush -> Embuscade Totale;
  Crew -> équipage; Staff -> personnel; wave -> vague
- Titan -> Titan; Titan Plating -> Blindage de Titan; Scrap -> Ferraille; Prize Token -> Jeton Prix; Merit Token -> Jeton de Mérite; Mastery Token -> Jeton Mastery; EP -> PE
- Deploy -> Déployer; Place -> Placer; Gather -> Rassembler; Staff (verb) -> Recruter du personnel; Neutrality -> Neutralité; Cooldown -> Recharge

Units: class word first, English name, then modifiers ("Cuirassé Hammerhead d'Élite")
- Battleship -> Cuirassé (m); Carrier -> Porte-avions (m, pl same); Gunboat/Gunship -> Canonnière (f); Submarine/Sub -> Sous-marin (m, pl Sous-marins); Destroyer -> Destroyer (m);
  Cruiser -> Croiseur (m); Patrol Boat -> Patrouilleur (m); Boat -> Vedette (f); Hovercraft -> Aéroglisseur (m)
- Fighter -> Chasseur (m); Bomber -> Bombardier (m); Airship/Copter/Helicopter/Chopper -> Hélicoptère (m) (the game's "Airship" class = helicopters; Zeppelin Airship -> Dirigeable Zeppelin);
  VTOL -> ADAV (m); Autogyro -> Autogire (m); Drone -> Drone (m)
- Tank -> Char (m); Tankette -> Chenillette (f); Infantry -> Infanterie (f, pl Infanteries); Soldiers -> Soldats (m pl); Artillery -> Artillerie (f, pl Artilleries); AFV/APC/IFV kept (m);
  Truck -> Camion (m); Halftrack -> Half-track (m); Interceptor -> Intercepteur (m); Commando -> Commando (m)
- Modifiers: Elite -> d'Élite; Super X -> Super X; Lightning -> Éclair; Blazing -> Flamboyant/e/s; Spec Ops -> des Forces Spéciales; Secret Service -> des Services Secrets;
  Gold/Golden -> d'Or; Platinum -> de Platine; LE -> É.L.; Advanced -> Avancé/e; Heavy -> Lourd/e; Light -> Léger/Légère; Vintage -> d'Époque; Stealth -> Furtif/Furtive;
  Assault -> d'Assaut; Strike/Attack -> d'Attaque; Rocket -> Lance-roquettes; Recon -> de Reconnaissance; Missile -> Lance-missiles; Hypersonic -> Hypersonique; Supersonic -> Supersonique
- Fixed: Cadet Soldiers -> Soldats Cadets; Grunt Soldiers -> Simples Soldats; Bazooka Soldiers -> Soldats Bazooka; Mechanized Soldiers -> Soldats Mécanisés; Rocket Soldiers -> Soldats Lance-roquettes;
  Field Artillery -> Artillerie de Campagne; Cannon Artillery -> Artillerie à Canon; Heavy Artillery -> Artillerie Lourde; Howitzer Artillery -> Artillerie Obusier; Armored Tank -> Char Blindé;
  Ironclad Gunboat -> Canonnière Cuirassée; Supercarrier -> Super Porte-avions; Super Dimensional Carrier -> Porte-avions Superdimensionnel; Hospital Ship -> Navire-hôpital; Dragon Boat -> Bateau-dragon

Buildings (fixed)
- Barracks -> Caserne; Hangar -> Hangar; Shipyard -> Chantier Naval; Experimental X -> X Expérimental/e; Research Lab -> Laboratoire de Recherche (Army/Navy/Air Force: de l'Armée de Terre/de la Marine/de l'Armée de l'Air);
  Farm -> Ferme; Ore Mine -> Mine; Oil Well -> Puits de Pétrole; Lumber Mill -> Scierie; Market -> Marché; Parliament -> Parlement; Government Building -> Bâtiment Gouvernemental;
  Treasury -> Trésor; Mint -> Hôtel de la Monnaie; Defense Tower -> Tour de Défense; Power-Up Factory -> Usine de Power-Ups; Depot -> Dépôt (Air/Naval/Army Depot -> Dépôt Aérien/Naval/de l'Armée de Terre);
  Strike Team HQ -> QG des Escouades d'Assaut; Espionage HQ -> QG de l'Espionnage; Prison Camp -> Camp de Prisonniers; Neighborhood -> Quartier (Block -> Pâté de maisons);
  Energy Cradle -> Berceau d'Énergie; Element Z Collider -> Collisionneur d'Élément Z; Treasure Vault -> Chambre Forte; World Parliament -> Parlement Mondial; Surveillance Tower -> Tour de Surveillance
- Houses: Island Hut -> Hutte Insulaire; Stilt House -> Maison sur Pilotis; Bungalow -> Bungalow; Cottage -> Cottage; Brick House -> Maison en Briques; Executive Mansion -> Résidence Présidentielle

Power-Ups (fixed)
- Field Repairs -> Réparations de Terrain; Explosive Ammo -> Munitions Explosives; Power Drain -> Drain d'Énergie; Air Strike -> Frappe Aérienne; Missile Attack -> Attaque de Missiles;
  Hunker Down -> Retranchement; Accuracy -> Précision; Evasion -> Esquive; Power Burst -> Décharge de Puissance; Tactical Nuke -> Bombe Nucléaire Tactique; Nuke -> Bombe Nucléaire;
  Acid Blast -> Explosion Acide; Poison Gas -> Gaz Toxique; Target Jammer -> Brouilleur de Cible; EMP -> IEM; Blazing Ammo -> Munitions Incendiaires; Shrapnel Blast -> Explosion de Shrapnels

More fixed names
- Bounty Center -> Centre des Primes; Super Ore Mine -> Super Mine; Grand Citadel -> Grande Citadelle; Intelligence Bureau -> Bureau du Renseignement; Missile Launch Station -> Station de Lancement de Missiles;
  Farm Camp -> Camp Agricole; Commando Assault Yard -> Terrain d'Assaut des Commandos; Amity Naval Station -> Station Navale Amity; Dog Park -> Parc Canin; Drone Command Center -> Centre de Commandement des Drones;
  VR Training Simulator -> Simulateur d'Entraînement VR; Pyrovoltaic Harness -> Harnais Pyrovoltaïque; Amity Lighthouse -> Phare Amity; Lighthouse -> Phare; High Altitude Magnetic Snare -> Piège Magnétique de Haute Altitude;
  Black Market -> Marché Noir; Titan Lab -> Laboratoire Titan; World Embassy -> Ambassade Mondiale; Element Z Refinery -> Raffinerie d'Élément Z; Element Z Regenerator -> Régénérateur d'Élément Z;
  Defense Force -> Force de Défense; Attack Force -> Force d'Attaque; Golden Villain Unit -> Unité de Méchant d'Or; Allied Monetary Fund -> Fonds Monétaire Allié; Naval Strike Missile -> Missile d'Attaque Navale
- Quest-series titles are translated ("X 1 of 3" -> "X 1 sur 3").
- Never elide before player tokens: 'que @A', 'de @A' (not qu'@A / d'@A).
- {rare}/{nrare1-4} become ore names (Aluminium, Cuivre, Or, Fer, Uranium): never put du/de/le/à right before them; write 'du minerai {rare}', 'le minerai {rare}', '{total} {rare}'.
