# Portuguese glossary (game texts)

Used by tools/i18n.py translation passes. Keep every chunk consistent with this list.

Style
- Brazilian Portuguese, "você" form for the player (imperative: Construa, Colete, Lute, Vença), the player is "Comandante" (Scarlett/Sarah may say "Senhor" for "Sir").
- Villains are informal and mocking (insults ok). Short UI labels: sentence case is fine ("Enviar peça"). Natural game Portuguese, no word-for-word calques.
- Keep {placeholders}, <tags>, \n exactly.

Names kept in English
- Characters: The Raven, The Eel, Viper, The Duchess, Graves Girls, Kai Tana, Jada Bombs, Baron Crashalot, Dirk Digger, Von Helman, Beau LeChomp,
  Kung Fucius, Dan O'Might, Krunsch (Capitão Krunsch), Dr. Seabolt, Dra. Owari, Nurse Malady -> Enfermeira Malady, Sergeant Cross -> Sargento Cross, Steele, Scarlett, McCann/Mac.
- Places (Cape Pleasant, Tranquility Cove, Port Sylvan, Isla Azul, Pacificor, Lobster Bay...), Sun Storm, Valkyrie (Arma Valkyrie), Molten Reef, Battle Blitz, Battle Games, Fleet Week,
  Liberty Bond(s), Black Ops, Lucky Shot (Sorteio Lucky Shot), Capsule Suites, Mastery (Ficha de Mastery), Power-Up(s), XP.
- UNIT PROPER NAMES STAY ENGLISH; only the class word and modifiers are Portuguese (see Units). Animal collectibles (hornets, scorpions, spiders, birds) are translated.
- Internal/dev strings stay English as-is: InvisibleTask, auto_complete, "Invisible Grant ...", "Premade ... LE fight", TEMP, TITLE, HINT, DESCRIPTION, Grant quest...

Combat
- Direct Hit! -> Acerto direto!   Critical Hit! -> Golpe crítico!   Critical Kill! -> Abate crítico!   Glancing Blow! -> De raspão!   Miss! -> Errou!
- Great Target! -> Ótimo alvo!   Fair Target! -> Alvo razoável!   Poor Target! -> Alvo ruim!

Terms
- Empire Points -> Pontos de Império (PI); Coins -> Moedas; Cash -> Dinheiro; Oil -> Petróleo; Wood -> Madeira; Ore -> Minério; Crops -> Plantações; Energy -> Energia; Element Z -> Elemento Z
- Battle -> Batalha; Fight -> Combate; Campaign -> Campanha; Survival Mode -> Modo Sobrevivência; World Domination -> Dominação Mundial; Dominance -> Dominação; Fleet -> Frota; Retreat -> Retirada
- Quest -> Missão; Task -> Tarefa; Neighbor(s) -> Vizinho(s); Ally/Allies -> Aliado(s); Alliance -> Aliança; Dark Alliance -> Aliança Sombria (AS); Empire -> Império
- Upgrade -> Melhorar/Melhoria; Research -> Pesquisa; Inventory -> Inventário; Speed up -> Acelerar; Collect -> Coletar (rent: Cobrar aluguel); Harvest -> Colher; Unwither -> Reviver
- Strength -> Força; Repair -> Reparar; Headquarters/HQ -> Quartel-General; Level Up! -> Você subiu de nível!; Victory! -> Vitória!; Defeat -> Derrota
- Red Hearts -> Corações Vermelhos; Black Hearts -> Corações Negros; Honor -> Honra; Infamy -> Infâmia; Repel invasion -> Repelir invasão; Pillage -> Saquear; Invade -> Invadir
- Parts -> peças; Strike Team(s) -> Equipe(s) de Assalto; Ambush -> Emboscada; Mind Control -> Controle Mental; Crew -> tripulação; Staff -> equipe/funcionários; wave -> onda
- Titan -> Titã; Titan Plating -> Blindagem de Titã; Scrap -> Sucata; Prize Token -> Ficha de Prêmio; Merit Token -> Ficha de Mérito; Mastery Token -> Ficha de Mastery; EP -> PI

Units: class word first, English name, then modifiers ("Encouraçado Hammerhead de Elite")
- Battleship -> Encouraçado (m); Carrier -> Porta-aviões (m, pl same); Gunboat/Gunship -> Canhoneira (f); Submarine/Sub -> Submarino (m); Destroyer -> Destróier (m);
  Cruiser -> Cruzador (m); Patrol Boat -> Lancha-patrulha (f, pl Lanchas-patrulha); Boat -> Lancha (f); Hovercraft -> Hovercraft (m)
- Fighter -> Caça (m); Bomber -> Bombardeiro (m); Airship/Copter/Helicopter/Chopper -> Helicóptero (m); VTOL -> VTOL (m); Autogyro -> Autogiro (m); Drone -> Drone (m)
- Tank -> Tanque (m); Tankette -> Tanquete (m); Infantry -> Infantaria (f); Soldiers -> Soldados (m pl); Artillery -> Artilharia (f); AFV/APC/IFV -> AFV/APC/VCI (m); Truck -> Caminhão (m); Halftrack -> Meia-lagarta (m)
- Modifiers: Elite -> de Elite; Super X -> Super X; Lightning -> Relâmpago; Blazing -> Flamejante(s); Spec Ops -> de Operações Especiais; Secret Service -> do Serviço Secreto;
  Gold/Golden -> de Ouro; Platinum -> de Platina; LE -> LE; Advanced -> Avançado/a; Heavy -> Pesado/a; Light -> Leve; Vintage -> Antigo/a; Stealth -> Furtivo/a;
  Assault -> de Assalto; Strike/Attack -> de Ataque; Rocket -> de Foguetes; Recon -> de Reconhecimento; Missile -> de Mísseis; Hypersonic -> Hipersônico; Supersonic -> Supersônico
- Fixed: Cadet Soldiers -> Soldados Cadetes; Grunt Soldiers -> Soldados Rasos; Bazooka Soldiers -> Soldados Bazooka; Mechanized Soldiers -> Soldados Mecanizados; Rocket Soldiers -> Soldados de Foguetes;
  Field Artillery -> Artilharia de Campanha; Cannon Artillery -> Artilharia de Canhão; Heavy Artillery -> Artilharia Pesada; Howitzer Artillery -> Artilharia de Obus; Armored Tank -> Tanque Blindado;
  Ironclad Gunboat -> Canhoneira Couraçada; Supercarrier -> Superporta-aviões; Super Dimensional Carrier -> Porta-aviões Superdimensional; Hospital Ship -> Navio-Hospital; Dragon Boat -> Lancha Dragon

Buildings (fixed)
- Barracks -> Quartel; Hangar -> Hangar; Shipyard -> Estaleiro; Experimental X -> X Experimental; Research Lab -> Laboratório de Pesquisa;
  Farm -> Fazenda; Ore Mine -> Mina de Minério; Oil Well -> Poço de Petróleo; Lumber Mill -> Serraria; Market -> Mercado; Parliament -> Parlamento; Government Building -> Edifício do Governo;
  Treasury -> Tesouraria; Mint -> Casa da Moeda; Defense Tower -> Torre de Defesa; Power-Up Factory -> Fábrica de Power-Ups; Depot -> Depósito (Air/Naval/Army Depot -> Depósito Aéreo/Naval/do Exército);
  Strike Team HQ -> Quartel-General de Equipes de Assalto; Espionage HQ -> Quartel de Espionagem; Prison Camp -> Campo de Prisioneiros; Neighborhood -> Bairro (Block -> Quarteirão);
  Energy Cradle -> Berço de Energia; Element Z Collider -> Colisor de Elemento Z; Treasure Vault -> Cofre do Tesouro; World Parliament -> Parlamento Mundial; Surveillance Tower -> Torre de Vigilância
- Houses: Island Hut -> Cabana Insular; Stilt House -> Palafita; Bungalow -> Bangalô; Cottage -> Chalé; Brick House -> Casa de Tijolos; Executive Mansion -> Mansão Executiva

Power-Ups (fixed)
- Field Repairs -> Reparos de Campo; Explosive Ammo -> Munição Explosiva; Power Drain -> Dreno de Energia; Air Strike -> Ataque Aéreo; Missile Attack -> Ataque de Mísseis;
  Hunker Down -> Entrincheirar; Accuracy -> Precisão; Evasion -> Evasão; Power Burst -> Explosão de Poder; Tactical Nuke -> Bomba Nuclear Tática; Nuke -> Bomba Nuclear; Acid Blast -> Explosão Ácida;
  Poison Gas -> Gás Venenoso; Target Jammer -> Bloqueador de Alvo; EMP -> PEM; Blazing Ammo -> Munição Flamejante; Shrapnel Blast -> Explosão de Estilhaços

More fixed names
- Bounty Center -> Centro de Recompensas; Super Ore Mine -> Super Mina de Minério; Grand Citadel -> Grande Cidadela; Intelligence Bureau -> Agência de Inteligência;
  Turkmen Assembly -> Assembleia Turcomena; Cyber Warfare Facility -> Instalação de Guerra Cibernética; La Station Militaire (kept); Farm Camp -> Acampamento Agrícola;
  Commando Assault Yard -> Pátio de Assalto Comando; Amity Naval Station -> Estação Naval Amity; Dog Park -> Parque para Cães; Drone Command Center -> Centro de Comando de Drones;
  VR Training Simulator -> Simulador de Treinamento RV; Pyrovoltaic Harness -> Arnês Pirovoltaico; Amity Lighthouse -> Farol Amity; High Altitude Magnetic Snare -> Armadilha Magnética de Alta Altitude;
  Black Market -> Mercado Negro; Titan Lab -> Laboratório Titã; Missile Launch Station -> Estação de Lançamento de Mísseis; World Embassy -> Embaixada Mundial; Element Z Refinery -> Refinaria de Elemento Z;
  Element Z Regenerator -> Regenerador de Elemento Z; Heavenly Ruler's Palace -> Palácio do Soberano Celestial; Defense Force -> Força de Defesa; Attack Force -> Força de Ataque;
  Golden Villain Unit -> Unidade de Ouro de Vilão; Capture Points -> Pontos de Captura
- Quest-series titles are translated, same idea as Spanish (Furious Five -> Cinco Furiosos, Sovereign Sentinels -> Sentinelas Soberanos, Dangerous Deployment -> Mobilização Perigosa,
  Assailant Ambush -> Emboscada do Agressor, Ordinance Outrage -> Indignação da Artilharia, Fierce Fighters -> Lutadores Ferozes, Combat Companions -> Companheiros de Combate,
  Veteran Warriors -> Guerreiros Veteranos, Menacing Mercenaries -> Mercenários Ameaçadores, Red Rampage -> Fúria Vermelha); "X 1 of 3" -> "X 1 de 3".
- Recheck 2026-12-25: The Duchess -> "a Duquesa" everywhere (was mixed; 49 lines already used Duquesa), Allied Monetary Fund -> Fundo Monetário Aliado.
