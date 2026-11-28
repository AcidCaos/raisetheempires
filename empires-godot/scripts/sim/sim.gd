class_name Sim
extends RefCounted

# the offline "server": owns the session dictionary (same shape as the flask session the python
# server stores: user_object, quests, fleets, battle, campaign, population, ...) and the engines.

var session: Dictionary = {}
var fixed_now := -1.0          # seconds; >= 0 freezes the clock (tests / oracle replay)
var log_enabled := false

var sm: SimStateMachine
var quests: SimQuests
var services: SimServices
var battle: SimBattle


func _init(p_session: Dictionary = {}) -> void:
	GameData.ensure_loaded()
	session = p_session
	sm = SimStateMachine.new(self)
	quests = SimQuests.new(self)
	services = SimServices.new(self)
	battle = SimBattle.new(self)


func now() -> float:
	return fixed_now if fixed_now >= 0.0 else Time.get_unix_time_from_system()


func log(a: Variant, b: Variant = null, c: Variant = null, d: Variant = null) -> void:
	if log_enabled:
		print(" ".join([a, b, c, d].filter(func(x): return x != null).map(func(x): return str(x))))


func user() -> Dictionary:
	return session.user_object


func player() -> Dictionary:
	return session.user_object.userInfo.player


func world() -> Dictionary:
	return session.user_object.userInfo.world


# ------------------------------------------------------------------ rng (quest_engine)
# multiply-with-carry, bit exact with the AS3 client and the python server

static func mwc_step(z: int, w: int) -> Array:
	z = (36969 * (z & 65535) + ((z >> 16) & 65535)) & 0xFFFFFFFF
	w = (18000 * (w & 65535) + ((w >> 16) & 65535)) & 0xFFFFFFFF
	return [z, w, ((z << 16) + w) & 0xFFFFFFFF]


func _roll(zkey: String, wkey: String) -> int:
	var wd := world()
	var r := mwc_step(int(wd[zkey]), int(wd[wkey]))
	wd[zkey] = r[0]
	wd[wkey] = r[1]
	return r[2]


static func to_float3(n: int) -> float:
	return floorf(float(n) / 4294967295.0 * 1000.0) / 1000.0


func roll_random() -> int:
	return _roll("randSeedZ", "randSeedW")


func roll_random_float() -> float:
	return to_float3(roll_random())


func roll_random_between(a: float, b: float) -> float:
	return roll_random_float() * (b - a) + a


func roll_reward_random() -> int:
	return _roll("rewardRandSeedZ", "rewardRandSeedW")


func roll_reward_random_float() -> float:
	return to_float3(roll_reward_random())


func roll_reward_random_between(a: float, b: float) -> float:
	return roll_reward_random_float() * (b - a) + a


# ------------------------------------------------------------------ game_settings helpers

func replenish_energy() -> void:
	var p := player()
	var current_energy_max: Variant = max(p.energy, p.energyMax)
	var t := now()
	var elapsed: float = t - float(p.lastEnergyCheck)
	var replenished := floorf(elapsed / 300.0)
	p.energy = min(p.energy + replenished, current_energy_max)
	p.lastEnergyCheck = t - fposmod(t - float(p.lastEnergyCheck) + 1.0, 300.0)


func unlock_expansion(index: int) -> void:
	var data: Array = player().expansions.data
	var idx := index >> 5
	data[idx] = int(data[idx]) | (1 << (index - (idx << 5)))


func relock_expansion(index: int) -> void:
	var data: Array = player().expansions.data
	var idx := index >> 5
	data[idx] = int(data[idx]) & ~(1 << (index - (idx << 5)))


func lookup_yield() -> int:
	var yields := {}
	for e: Dictionary in GameData.items_with_workers_yield():
		yields[e["-name"]] = SimUtil.i(e["yield"]["-workers"])
	var total := 0
	for o: Dictionary in world().objects:
		if yields.has(o.itemName):
			total += yields[o.itemName]
	return total


# ------------------------------------------------------------------ save_engine helpers

func lookup_object(id: Variant) -> Dictionary:
	for o: Dictionary in world().objects:
		if SimUtil.s(o.id) == SimUtil.s(id):
			return o
	push_error("no object with id %s" % id)
	return {}


static func lookup_object_save(save: Dictionary, id: Variant) -> Dictionary:
	for o: Dictionary in save.user_object.userInfo.world.objects:
		if SimUtil.s(o.id) == SimUtil.s(id):
			return o
	return {}


func lookup_objects_by_item_name(name: String) -> Array:
	return world().objects.filter(func(e): return e.itemName == name)


# python nests the previous backup too (unbounded growth); one level is kept here, it is excluded
# from oracle comparison and never written to disk (SaveSystem keeps file backups instead)
const BACKUP_KEYS := ["user_object", "quests", "battle", "fleets", "population", "saved", "saved_on",
	"save_version", "original_save_version"]


func create_backup(message: String) -> void:
	var t := now()
	var b := {}
	for k: String in BACKUP_KEYS:
		if session.has(k):
			b[k] = session[k]
	b = b.duplicate(true)
	session.backup = b
	session.saved_on = t
	b.replaced_on = t
	b.message = message
