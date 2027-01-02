# Turkish glossary (game texts)

Used by tools/i18n.py translation passes. Keep every chunk consistent with this list.
Write proper Turkish (ç ğ ı İ ö ş ü); `build tr` maps ğ ş İ Ğ Ş -> g s I G S because the game fonts lack them.

Style
- Player is addressed with "siz" in sentences (İnşa edin, Toplayın, Savaşın, Kazanın); the player is "Komutan" ("Sir" -> "Efendim").
- Short buttons / UI labels use the bare verb or noun, title-like ("Satın Al", "Gönder", "Topla", "Parça Gönder").
- Mac is colloquial ("Boss" -> "patron"). Villains use "sen" and mock (insults ok).
- Natural Turkish word order (verb last); no word-for-word calques.
- No grammatical gender: {x,fem}/{x,masc}/{x,name} tokens are kept as in English.
- Keep {placeholders}, <tags>, \n exactly.

Placeholders and suffixes
- Turkish case endings cannot be attached to a {placeholder} (the inserted word decides the vowel harmony).
  Put placeholders in the bare (nominative) position, or after a colon, or before a fixed noun that takes the ending:
  "{building} binasında" is NOT used (names already contain the class word); use "Şurada inşa edilir: {building}." / "{unit} birimi" / "{name} adlı oyuncu" / "{amount} adet {item}".
- Numbers are followed by the singular: "{amount} Tank". Hence the plain plural name lines ("Tanks") are written in the singular
  ("Bull Tankı"), "some X" -> "birkaç X" (singular), "the Xs" -> real plural ("Bull Tankları"), "the X" / "a X" -> "X" / "bir X".

Names kept in English
- Characters: The Raven (Raven), The Eel (Eel), Viper, The Duchess (Düşes), Graves Girls, Kai Tana, Jada Bombs, Baron Crashalot (Baron Crashalot), Dirk Digger, Von Helman,
  Beau LeChomp, Kung Fucius, Dan O'Might, Captain Krunsch (Kaptan Krunsch), Dr. Seabolt, Dr. Owari, Nurse Malady (Hemşire Malady), Sergeant Cross (Çavuş Cross), Steele, Scarlett, McCann/Mac.
- Places (Cape Pleasant, Tranquility Cove, Port Sylvan, Isla Azul, Pacificor, Lobster Bay...), Sun Storm, Valkyrie, Molten Reef, Battle Blitz, Battle Games, Fleet Week,
  Liberty Bond(s), Black Ops, Lucky Shot, Capsule Suites, Mastery (Mastery Jetonu), Power-Up (pl. Power-Up'lar), XP.
- UNIT PROPER NAMES STAY ENGLISH; class word and modifiers are Turkish (see Units). Animal collectibles are translated.
- Internal/dev strings stay English as-is: InvisibleTask, auto_complete, "Invisible Grant ...", "Premade ... LE fight", TEMP, TITLE, HINT, DESCRIPTION, Grant quest...

Combat
- Direct Hit! -> Tam İsabet!   Critical Hit! -> Kritik Vuruş!   Critical Kill! -> Kritik Öldürme!   Glancing Blow! -> Sıyırdı!   Miss! -> Iska!
- Great Target! -> Harika Hedef!   Fair Target! -> İdare Eder Hedef!   Poor Target! -> Zayıf Hedef!

Terms
- Empire Points -> İmparatorluk Puanı (İP); Coins -> Para; Cash -> Nakit; Oil -> Petrol; Wood -> Odun; Ore -> Cevher; Crops -> Ürün(ler); Energy -> Enerji; Element Z -> Element Z
- Battle -> Savaş; Fight -> Çatışma; Campaign -> Kampanya; Survival Mode -> Hayatta Kalma Modu; World Domination -> Dünya Hâkimiyeti; Dominance -> Hâkimiyet; Fleet -> Filo; Retreat -> Geri Çekil
- Quest -> Görev; Task -> Hedef; Neighbor(s) -> Komşu(lar); Ally/Allies -> Müttefik(ler); Alliance -> İttifak; Dark Alliance -> Karanlık İttifak (Kİ); Empire -> İmparatorluk
- Upgrade -> Yükselt / Yükseltme; Research -> Araştırma; Inventory -> Envanter; Speed up -> Hızlandır; Collect -> Topla (rent: Kira topla); Harvest -> Hasat et; Unwither -> Canlandır
- Strength -> Güç; Repair -> Onar; Headquarters/HQ -> Karargâh; Level Up! -> Seviye Atladınız!; Victory! -> Zafer!; Defeat -> Yenilgi
- Red Hearts -> Kırmızı Kalp; Black Hearts -> Siyah Kalp; Honor -> Onur; Infamy -> Kötü Şöhret; Repel invasion -> İstilayı püskürt; Pillage -> Yağmala; Invade -> İstila et
- Parts -> parça; Strike Team(s) -> Vurucu Tim; Ambush -> Pusu; Mind Control -> Zihin Kontrolü; Crew -> mürettebat; Staff -> personel; wave -> dalga
- Titan -> Titan; Titan Plating -> Titan Kaplaması; Scrap -> Hurda; Prize Token -> Ödül Jetonu; Merit Token -> Liyakat Jetonu; Mastery Token -> Mastery Jetonu
- Deploy -> Konuşlandır; Place -> Yerleştir; Gather -> Topla; Staff (verb) -> Personel ata; Gift -> Hediye; Request -> İste; Send -> Gönder

Units: modifiers first, English name, then the class word in compound form ("Elit Hammerhead Savaş Gemisi", pl "Elit Hammerhead Savaş Gemileri")
- Battleship -> Savaş Gemisi; Carrier -> Uçak Gemisi; Gunboat/Gunship -> Gambot (X Gambotu); Submarine/Sub -> Denizaltı (X Denizaltısı); Destroyer -> Muhrip (X Muhribi);
  Cruiser -> Kruvazör (X Kruvazörü); Patrol Boat -> Devriye Botu; Boat -> Bot (X Botu); Hovercraft -> Hoverkraft (X Hoverkraftı)
- Fighter -> Savaş Uçağı; Bomber -> Bombardıman Uçağı; Airship/Copter/Helicopter/Chopper -> Helikopter (X Helikopteri); Zeppelin Airship -> Zeppelin Hava Gemisi;
  VTOL -> VTOL Uçağı; Autogyro -> Otojiro (X Otojirosu); Drone -> Dron (X Dronu); Interceptor -> Önleme Uçağı
- Tank -> Tank (X Tankı); Tankette -> Tanket (X Tanketi); Infantry -> Piyade (X Piyadesi); Soldiers -> Asker (X Askerleri); Artillery -> Topçu (X Topçusu);
  AFV/APC/IFV -> Zırhlı Araç (X Zırhlı Aracı); Truck -> Kamyon (X Kamyonu); Halftrack -> Yarı Paletli (X Yarı Paletlisi); Commando -> Komando (X Komandosu)
- Modifiers (prefix): Elite -> Elit; Super -> Süper; Lightning -> Yıldırım; Blazing -> Alevli; Spec Ops -> Özel Harekât; Secret Service -> Gizli Servis;
  Gold/Golden -> Altın; Platinum -> Platin; LE -> LE; Advanced -> Gelişmiş; Heavy -> Ağır; Light -> Hafif; Vintage -> Antika; Stealth -> Hayalet;
  Assault -> Taarruz; Strike/Attack -> Saldırı; Rocket -> Roketli; Recon -> Keşif; Missile -> Füzeli; Hypersonic -> Hipersonik; Supersonic -> Süpersonik; Armored/Ironclad -> Zırhlı; Torpedo -> Torpidolu
- Fixed: Cadet Soldiers -> Harbiyeli Askerler; Grunt Soldiers -> Acemi Askerler; Bazooka Soldiers -> Bazukalı Askerler; Mechanized Soldiers -> Mekanize Askerler; Rocket Soldiers -> Roketatarlı Askerler;
  Field Artillery -> Sahra Topçusu; Cannon Artillery -> Top Topçusu; Heavy Artillery -> Ağır Topçu; Howitzer Artillery -> Obüs Topçusu; Armored Tank -> Zırhlı Tank;
  Ironclad Gunboat -> Zırhlı Gambot; Supercarrier -> Süper Uçak Gemisi; Super Dimensional Carrier -> Süper Boyutlu Uçak Gemisi; Hospital Ship -> Hastane Gemisi; Dragon Boat -> Dragon Botu

Buildings (fixed)
- Barracks -> Kışla; Hangar -> Hangar; Shipyard -> Tersane; Experimental X -> Deneysel X; Research Lab -> Araştırma Laboratuvarı (Kara / Deniz / Hava Kuvvetleri Araştırma Laboratuvarı);
  Farm -> Çiftlik; Ore Mine -> Cevher Madeni; Oil Well -> Petrol Kuyusu; Lumber Mill -> Kereste Fabrikası; Market -> Pazar; Parliament -> Meclis; Government Building -> Hükümet Binası;
  Treasury -> Hazine; Mint -> Darphane; Defense Tower -> Savunma Kulesi; Power-Up Factory -> Power-Up Fabrikası; Depot -> Depo (Air/Naval/Army Depot -> Hava / Deniz / Kara Deposu);
  Strike Team HQ -> Vurucu Tim Karargâhı; Espionage HQ -> Casusluk Karargâhı; Prison Camp -> Esir Kampı; Neighborhood -> Mahalle (Block -> Blok);
  Energy Cradle -> Enerji Beşiği; Element Z Collider -> Element Z Çarpıştırıcısı; Treasure Vault -> Hazine Kasası; World Parliament -> Dünya Meclisi; Surveillance Tower -> Gözetleme Kulesi
- Houses: Island Hut -> Ada Kulübesi; Stilt House -> Kazıklı Ev; Bungalow -> Bungalov; Cottage -> Kır Evi; Brick House -> Tuğla Ev; Executive Mansion -> Başkanlık Konağı

Power-Ups (fixed)
- Field Repairs -> Saha Onarımı; Explosive Ammo -> Patlayıcı Mühimmat; Power Drain -> Güç Emici; Air Strike -> Hava Saldırısı; Missile Attack -> Füze Saldırısı;
  Hunker Down -> Siper Al; Accuracy -> İsabet; Evasion -> Kaçınma; Power Burst -> Güç Patlaması; Tactical Nuke -> Taktik Nükleer; Nuke -> Nükleer Bomba; Acid Blast -> Asit Patlaması;
  Poison Gas -> Zehirli Gaz; Target Jammer -> Hedef Karıştırıcı; EMP -> EMP; Blazing Ammo -> Alevli Mühimmat; Shrapnel Blast -> Şarapnel Patlaması

More fixed names
- Bounty Center -> Kelle Avı Merkezi; Super Ore Mine -> Süper Cevher Madeni; Grand Citadel -> Büyük Kale; Intelligence Bureau -> İstihbarat Bürosu;
  Turkmen Assembly -> Türkmen Meclisi; Cyber Warfare Facility -> Siber Savaş Tesisi; La Station Militaire (kept); Farm Camp -> Çiftlik Kampı;
  Commando Assault Yard -> Komando Taarruz Sahası; Amity Naval Station -> Amity Deniz Üssü; Dog Park -> Köpek Parkı; Drone Command Center -> Dron Komuta Merkezi;
  VR Training Simulator -> VR Eğitim Simülatörü; Pyrovoltaic Harness -> Pirovoltaik Koşum; Amity Lighthouse -> Amity Deniz Feneri; Lighthouse -> Deniz Feneri;
  High Altitude Magnetic Snare -> Yüksek İrtifa Manyetik Tuzağı; Black Market -> Karaborsa; Titan Lab -> Titan Laboratuvarı; Missile Launch Station -> Füze Fırlatma İstasyonu;
  World Embassy -> Dünya Büyükelçiliği; Element Z Refinery -> Element Z Rafinerisi; Element Z Regenerator -> Element Z Yenileyicisi; Heavenly Ruler's Palace -> Göksel Hükümdarın Sarayı;
  Defense Force -> Savunma Kuvveti; Attack Force -> Saldırı Kuvveti; Golden Villain Unit -> Altın Kötü Adam Birimi; Capture Points -> Ele Geçirme Puanı; Rose Garden -> Gül Bahçesi
- Quest-series titles are translated (Furious Five -> Öfkeli Beşli, Sovereign Sentinels -> Egemen Nöbetçiler, Dangerous Deployment -> Tehlikeli Konuşlanma,
  Assailant Ambush -> Saldırgan Pususu, Ordinance Outrage -> Mühimmat Öfkesi, Fierce Fighters -> Yaman Savaşçılar, Combat Companions -> Savaş Yoldaşları,
  Veteran Warriors -> Kıdemli Savaşçılar, Menacing Mercenaries -> Tehditkâr Paralı Askerler, Red Rampage -> Kızıl Kıyım); "X 1 of 3" -> "X 1/3".

Decisions from the prose pass (chunks 039-070)
- Villain names: Graves Girls (kept as proper name, "Graves Girls'ü"), Hemşire Malady, Düşes, Çvş./Çavuş Dan O'Might, Profesör Von Helman, Kaptan Krunsch, Raven, Eel.
- Kept English: Capsule Suites, Mastery (Mastery Jetonu), Battle Games, Battle Blitz, La Station Militaire, Liberty Bond, dev/internal strings (Invisible..., TEMP..., TITLE, HINT).
- Watchtower -> Nöbet Kulesi (Surveillance Tower = Gözetleme Kulesi); Democracy by Warfare -> Savaş Yoluyla Demokrasi (SYD).
- Land/Air/Sea Weapon Center -> Kara/Hava/Deniz Silah Merkezi; Prison Camp -> Esir Kampı; Neighborhood -> Mahalle (Block -> Blok).
- Ordinal with placeholder: "{wave}. Dalgaya", "{levelNum}. seviyede" (dot, no suffix on the placeholder); percent: "%{amount}".
- UI tooltips "Click to X {resource}" -> "X için tıklayın: {resource}".
- Recheck 2026-12-25: 'Ask friends for X' task titles -> '... isteyin' (were informal 'iste', 248 lines); Campaign always Kampanya (12 lines said Sefer); 'Pair of X' items: Bir Çift X / bir çift X / birkaç çift X / Çift X (no 'bir Bir Çift'); Allied Monetary Fund -> Müttefik Para Fonu.
