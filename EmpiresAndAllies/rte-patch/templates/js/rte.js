// Shared by the main menu (menu.html) and the game page (mobile.html): the player's settings and the texts.
const SETTINGS_KEY = "rte_mobile_settings";
const settings = { lang: "id", ui: "normal", gfx: "balanced", renderer: "auto", touch: "simple", sound: "on" };
try { Object.assign(settings, JSON.parse(localStorage.getItem(SETTINGS_KEY) || "{}")); } catch (e) {}
if (settings.renderer === "webgpu") settings.renderer = "auto";   // removed option (could hang)
function saveSettings() {
	try { localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings)); } catch (e) {}
	// The server picks the game text file (en_US.xml) by this cookie: "en" = original English, else Indonesian.
	document.cookie = "rte_lang=" + settings.lang + "; Path=/; Max-Age=31536000";
}
saveSettings();

// key: [Indonesian, English]
const TEXT = {
	continue: ["Lanjutkan", "Continue"], newGame: ["Permainan baru", "New game"], loadGame: ["Muat permainan", "Load game"],
	settings: ["Pengaturan", "Settings"], credits: ["Kredit", "Credits"], back: ["Kembali", "Back"], level: ["level", "level"],
	picture: ["Gambar", "Picture"], medals: ["medali", "medals"], coins: ["Koin", "Coins"], lastPlayed: ["Terakhir dimainkan", "Last played"],
	play: ["Main", "Play"], exportSave: ["Ekspor salinan", "Export copy"], importSave: ["Impor simpanan", "Import save"],
	holdErase: ["Tahan untuk hapus", "Hold to erase"], undo: ["Urungkan", "Undo"], restore: ["Pulihkan", "Restore"],
	inTrash: ["ada di tempat sampah selama 7 hari", "is in the trash for 7 days"], trashed: ["Di tempat sampah", "In the trash"],
	pickSave: ["Pilih simpanan, atau mulai permainan baru.", "Pick a save, or start a new game."],
	imported: ["Simpanan ditambahkan", "Save added"], badImport: ["Berkas ini bukan simpanan yang utuh. Tidak ada yang berubah.", "This file is not a complete save. Nothing was changed."],
	failed: ["Gagal. Coba lagi.", "That did not work. Try again."],
	pickCommander: ["Pilih komandanmu", "Pick your commander"], commander: ["Komandan", "Commander"], islandName: ["Nama pulau", "Island name"],
	othersStay: ["Simpananmu yang lain tetap aman.", "Your other saves stay as they are."], start: ["Mulai bermain", "Start game"],
	paused: ["Jeda", "Paused"], menu: ["Menu", "Menu"], resume: ["Lanjut main", "Resume"], mainMenu: ["Menu utama", "Main menu"],
	saving: ["Menyimpan…", "Saving…"], close: ["Tutup", "Close"], apply: ["Muat ulang untuk menerapkan", "Restart to apply"],
	loading: ["Memuat pulau", "Loading island"], cantStart: ["Gagal memulai", "Could not start"], tip: ["Tips", "Tip"],
	zoomIn: ["Perbesar", "Zoom in"], zoomOut: ["Perkecil", "Zoom out"], friends: ["Teman", "Friends"], hide: ["Tutup", "Hide"],
	rotate: ["Putar ponselmu ke posisi mendatar untuk bermain", "Rotate your phone to landscape to play"],
	placeHint: ["Geser untuk memindahkan. Ketuk bangunannya untuk menaruh.", "Drag to move it. Tap the building to put it down."],
	moveHint: ["Tahan bangunan lalu geser untuk memindahkannya.", "Hold a building, then drag it to move it."],
	addMedals: ["Tambah medali", "Add medals"], noMedals: ["Medali tidak bisa ditambahkan", "Could not add medals"],
	nowMedals: ["sekarang", "now"], medalsLater: ["muat ulang permainan untuk melihatnya", "restart the game to see them"],
	cOriginal: ["Permainan asli", "Original game"], cOriginalText: ["Empires & Allies dan semua gambarnya milik Zynga.", "Empires & Allies and all its art belong to Zynga."],
	cServerText: ["Server permainan yang menghidupkannya kembali, oleh AcidCaos dan tim Raise The Empires.", "The game server that brought it back, by AcidCaos and the Raise The Empires team."],
	cRuffleText: ["Pemutar Flash yang menjalankan permainan ini di ponselmu.", "The Flash player that runs the game on your phone."],
	cPort: ["Port Android", "Android port"], cPortText: ["Oleh Abinpramudya, dibuat dengan bantuan AI. Proyek penggemar gratis, tidak terkait dengan Zynga.", "By Abinpramudya, made with AI help. A free fan project, not linked to Zynga."],
};
const TIPS = [
	["Cubit layar dengan dua jari untuk memperbesar atau memperkecil pulau.", "Pinch with two fingers to zoom the island in and out."],
	["Tahan jari di atas bangunan untuk melihat keterangannya.", "Hold a finger on a building to see what it is doing."],
	["Ketuk tombol menu di kanan atas untuk membuka pengaturan atau menu utama.", "Tap the menu button at the top right for settings and the main menu."],
	["Permainan disimpan otomatis setiap kali kamu melakukan sesuatu.", "The game saves by itself every time you do something."],
	["Tombol terasa kecil? Ubah ukuran UI di Pengaturan.", "Buttons too small? Change the UI size in Settings."],
];
const t = (key) => TEXT[key][settings.lang === "en" ? 1 : 0];
/** Fills in every element with data-t (text) or data-tl (label for screen readers). */
function translate() {
	document.documentElement.lang = settings.lang;
	document.querySelectorAll("[data-t]").forEach((e) => { e.textContent = t(e.dataset.t); });
	document.querySelectorAll("[data-tl]").forEach((e) => { e.setAttribute("aria-label", t(e.dataset.tl)); });
}

const SETTING_ROWS = [   // key, [label id, en], {value: [id, en]}, needs a restart of the game
	["lang", ["Bahasa", "Language"], { id: ["Bahasa Indonesia", "Bahasa Indonesia"], en: ["English", "English"] }, true],
	["ui", ["Ukuran UI", "UI size"], { normal: ["Normal", "Normal"], large: ["Besar", "Large"], xlarge: ["Sangat besar", "Extra large"] }, false],
	["gfx", ["Grafis", "Graphics"], { smooth: ["Lancar", "Smooth"], balanced: ["Seimbang", "Balanced"], sharp: ["Tajam", "Sharp"] }, true],
	["touch", ["Kontrol sentuh", "Touch controls"], { simple: ["Sentuh", "Touch"], advanced: ["Seperti mouse", "Like a mouse"] }, true],
	["sound", ["Suara", "Sound"], { on: ["Nyala", "On"], music: ["Musik saja", "Music only"], fx: ["Efek saja", "Effects only"], off: ["Mati", "Off"] }, false],
	["renderer", ["Perender", "Renderer"], { auto: ["Otomatis", "Auto"], "wgpu-webgl": ["WGPU-WebGL", "WGPU-WebGL"], webgl: ["WebGL", "WebGL"] }, true],
];
/** Draws the settings into box; changed(key, needsRestart) is called after each change. */
function drawSettings(box, changed) {
	const L = settings.lang === "en" ? 1 : 0;
	box.replaceChildren(...SETTING_ROWS.map(([key, label, options, restart]) => {
		const row = document.createElement("div"), name = document.createElement("span"), opts = document.createElement("div");
		name.className = "label"; name.textContent = label[L];
		opts.className = "opts"; opts.setAttribute("role", "group"); opts.setAttribute("aria-label", label[L]);
		for (const [value, text] of Object.entries(options)) {
			const b = document.createElement("button"), on = settings[key] === value;
			b.textContent = text[L]; b.className = on ? "on" : ""; b.setAttribute("aria-pressed", on);
			b.addEventListener("click", () => {
				if (settings[key] === value) return;
				settings[key] = value; saveSettings();
				drawSettings(box, changed); changed(key, restart);
			});
			opts.append(b);
		}
		row.append(name, opts);
		return row;
	}));
}
