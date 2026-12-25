// Globe language menu (home.html, ruffle.html, nodebug.html). The list opens on mouse hover (css/languages.css);
// clicking or tapping the globe also opens it, for touch screens. Picking a language stores it in the rte_lang
// cookie (the server reads it when the game loads its texts) and reloads the page so the game starts in it.
function toggleLanguageMenu() {
	document.getElementById("langMenu").classList.toggle("open");
}

function setLanguage(code) {
	document.cookie = "rte_lang=" + code + "; Path=/; Max-Age=31536000";
	location.reload();
}

document.addEventListener("click", function (e) {
	var menu = document.getElementById("langMenu");
	if (menu && !menu.contains(e.target)) menu.classList.remove("open");
});
