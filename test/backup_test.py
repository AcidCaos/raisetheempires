import json
import pickle
import sqlite3
import sys
import zlib
from contextlib import closing
from pathlib import Path

import pytest
from flask import Flask, session

import init_settings
import save_engine

empires_server = __import__('empires-server')
import quest_engine

app = Flask(__name__)
app.secret_key = 'test'

TEST_DIR = Path(__file__).parent


def database_paths(monkeypatch, my_games, root):
    """Where save.db and backups.db end up for a MyGamesPath and a Flask root folder."""
    my_games.mkdir(parents=True, exist_ok=True)
    root.mkdir(parents=True, exist_ok=True)
    monkeypatch.setitem(save_engine.config['InstallFolders'], 'MyGamesPath', str(my_games))
    save_db_path = save_engine.save_database_path(str(root), str(root / "instance"))
    return Path(save_db_path), Path(save_engine.backup_database_path(save_db_path))


def test_backups_next_to_save_db_when_running_from_source(monkeypatch, tmp_path):
    (tmp_path / "save.db").write_bytes(b"save")

    save_db, backups = database_paths(monkeypatch, tmp_path, tmp_path)

    assert save_db == tmp_path / "instance" / "save.db"
    assert backups == tmp_path / "instance" / "backups.db"


def test_backups_next_to_save_db_when_installed(monkeypatch, tmp_path):
    save_db, backups = database_paths(monkeypatch, tmp_path / "My Games", tmp_path / "app")

    assert save_db == tmp_path / "My Games" / "save.db"
    assert backups == tmp_path / "My Games" / "backups.db"


def test_backups_next_to_save_db_when_frozen(monkeypatch, tmp_path):
    monkeypatch.setattr(sys, "frozen", True, raising=False)
    monkeypatch.setattr(sys, "_MEIPASS", str(tmp_path / "temp" / "_MEI12345"), raising=False)
    monkeypatch.setattr(sys, "executable", str(tmp_path / "app" / "empires-server.exe"))
    root = save_engine.base_path()
    assert root == tmp_path / "app"

    assert database_paths(monkeypatch, tmp_path / "My Games", root) == \
        (tmp_path / "My Games" / "save.db", tmp_path / "My Games" / "backups.db")
    # a portable exe with MyGamesPath=. next to it behaves like running from source
    assert database_paths(monkeypatch, root, root) == \
        (root / "instance" / "save.db", root / "instance" / "backups.db")


def test_backups_db_in_my_games_path_is_moved_next_to_save_db(monkeypatch, tmp_path):
    (tmp_path / "save.db").write_bytes(b"save")
    (tmp_path / "backups.db").write_bytes(b"old backups")

    save_db, backups = database_paths(monkeypatch, tmp_path, tmp_path)

    assert backups.read_bytes() == b"old backups"
    assert not (tmp_path / "backups.db").exists()
    assert (tmp_path / "backup-save-db" / "backups.db").read_bytes() == b"old backups"


def test_backups_db_next_to_save_db_is_never_overwritten(monkeypatch, tmp_path):
    (tmp_path / "instance").mkdir()
    (tmp_path / "instance" / "backups.db").write_bytes(b"current backups")
    (tmp_path / "backups.db").write_bytes(b"old backups")

    save_db, backups = database_paths(monkeypatch, tmp_path, tmp_path)

    assert backups.read_bytes() == b"current backups"
    assert (tmp_path / "backups.db").read_bytes() == b"old backups"


def test_backups_are_stored_in_the_configured_database_url(backup_db, tmp_path):
    db_file = tmp_path / "elsewhere" / "my-backups.sqlite"
    db_file.parent.mkdir()
    backup_db.use_backup_database(f"sqlite:///{db_file}")
    save = {"session_id": "session:abc"}

    backup_db.store_backup("abc", {"message": "seed", "user_object": {"n": 1}})

    [(backup_id, info)] = backup_db.list_backups(save)
    assert info["message"] == "seed"
    assert backup_db.load_backup(save, backup_id)["user_object"] == {"n": 1}
    assert db_file.exists()


def test_a_failed_first_setup_of_backups_db_is_done_again_on_the_next_backup(backup_db, tmp_path, monkeypatch):
    legacy = tmp_path / "legacy-backups.db"
    with closing(sqlite3.connect(legacy)) as con, con:
        con.execute("CREATE TABLE backups (id INTEGER PRIMARY KEY AUTOINCREMENT, save_id TEXT NOT NULL, "
                    "saved_on REAL, replaced_on REAL, save_version TEXT, message TEXT, data BLOB NOT NULL)")
    backup_db.use_backup_database(f"sqlite:///{legacy}")
    real_inspect = backup_db.inspect
    calls = []

    def locked_once(engine):  # e.g. another program holds backups.db while the server adds the automatic column
        calls.append(engine)
        if len(calls) == 1:
            raise sqlite3.OperationalError("database is locked")
        return real_inspect(engine)
    monkeypatch.setattr(backup_db, "inspect", locked_once)
    with pytest.raises(sqlite3.OperationalError):
        backup_db.store_backup("abc", {"message": "first"})

    backup_db.store_backup("abc", {"message": "Level 2", "user_object": {"n": 2}}, automatic=True)

    assert [info["message"] for _, info in backup_db.list_backups({"session_id": "session:abc"})] == ["Level 2"]


def test_backups_db_written_with_the_sqlite3_module_still_works(backup_db, tmp_path):
    legacy = tmp_path / "legacy-backups.db"
    with closing(sqlite3.connect(legacy)) as con, con:
        # the schema backups.db files were created with before the backups were stored through SQLAlchemy
        con.execute("CREATE TABLE IF NOT EXISTS backups (id INTEGER PRIMARY KEY AUTOINCREMENT, save_id TEXT NOT NULL, "
                    "saved_on REAL, replaced_on REAL, save_version TEXT, message TEXT, data BLOB NOT NULL)")
        con.execute("CREATE INDEX IF NOT EXISTS backups_save_id ON backups (save_id, id)")
        con.execute("INSERT INTO backups (save_id, saved_on, replaced_on, save_version, message, data) "
                    "VALUES (?, ?, ?, ?, ?, ?)",
                    ("abc", 1.0, 2.0, "0.08a", "Level 5",
                     zlib.compress(pickle.dumps({"message": "Level 5", "user_object": {"n": 5}}))))
    backup_db.use_backup_database(f"sqlite:///{legacy}")
    save = {"session_id": "session:abc"}

    backup_db.store_backup("abc", {"message": "seed", "user_object": {"n": 6}})

    backups = backup_db.list_backups(save)
    assert [info["message"] for _, info in backups] == ["seed", "Level 5"]
    assert backup_db.load_backup(save, backups[1][0])["user_object"] == {"n": 5}


def test_level_ups_do_not_push_out_backups_made_on_purpose(backup_db):
    with app.test_request_context():
        with open(TEST_DIR / 'init_user.json', 'r') as f:
            session['user_object'] = json.load(f)
        session['quests'] = []
        player = session['user_object']["userInfo"]["player"]
        player["lastEnergyCheck"] = 0
        player["level"] = 1
        backup_db.create_backup("before cheat")
        # the experience cheat: enough xp for level 85 at once, which levels up 84 times
        levels = empires_server.game_settings['settings']['levels']['level']
        player["xp"] = int(next(l for l in levels if l["-num"] == "85")["-requiredXP"])

        quest_engine.do_rewards("Quest", [{"_type": "xp", "_count": "1"}], {"newPVE": 0})

        assert player["level"] == 85
        backups = backup_db.list_backups(session)
        assert [info["message"] for _, info in backups] == \
            ["Level %d" % n for n in range(85, 65, -1)] + ["before cheat"]
        assert backup_db.load_backup(session, backups[-1][0])["user_object"]["userInfo"]["player"]["level"] == 1


def test_max_backups_option_limits_automatic_backups(backup_db, monkeypatch):
    for name in ("max_backups", "open_browser"):
        monkeypatch.setattr(init_settings, name, getattr(init_settings, name))
    save = {"session_id": "session:abc"}

    monkeypatch.setattr(sys, "argv", ["empires-server.py", "--no-popup", "--max-backups=3"])
    init_settings.read_ops()
    backup_db.store_backup("abc", {"message": "seed"})
    for n in range(2, 8):
        backup_db.store_backup("abc", {"message": "Level %d" % n}, automatic=True)
    assert [info["message"] for _, info in backup_db.list_backups(save)] == ["Level 7", "Level 6", "Level 5", "seed"]

    monkeypatch.setattr(sys, "argv", ["empires-server.py", "--max-backups=0"])
    init_settings.read_ops()
    for n in range(8, 33):
        backup_db.store_backup("abc", {"message": "Level %d" % n}, automatic=True)
    assert len(backup_db.list_backups(save)) == 3 + 25 + 1

    monkeypatch.setattr(sys, "argv", ["empires-server.py", "--max-backups=-1"])
    with pytest.raises(SystemExit):
        init_settings.read_ops()


def test_backups_table_fits_a_save_on_other_databases():
    """A compressed level 85 save is several 100 KB: MySQL's plain BLOB stops at 64 KB and its FLOAT has 4 bytes,
    too few for a timestamp in seconds."""
    from sqlalchemy.dialects import mysql
    from sqlalchemy.schema import CreateTable
    ddl = str(CreateTable(save_engine.Backup.__table__).compile(dialect=mysql.dialect()))
    assert "data BLOB(4294967295) NOT NULL" in ddl
    assert "saved_on DOUBLE" in ddl and "replaced_on DOUBLE" in ddl


def test_backups_are_stored_without_pickle(backup_db, tmp_path):
    from battle_engine import BattleContext
    backup_db.store_backup("abc", {"message": "seed", "user_object": {"n": 1},
                                   "battle": ([30, 0], [10], [], BattleContext(map_name="m", island=2))})

    with closing(sqlite3.connect(tmp_path / "backups.db")) as con:
        [(data,)] = con.execute("SELECT data FROM backups").fetchall()
    assert zlib.decompress(data).startswith(b"msgpack:")
    [(backup_id, _)] = backup_db.list_backups({"session_id": "session:abc"})
    backup = backup_db.load_backup({"session_id": "session:abc"}, backup_id)
    assert backup["user_object"] == {"n": 1}
    assert backup["battle"] == [[30, 0], [10], [], {"type": "BattleContext", "map_name": "m", "island": 2,
                                                    "replaying": False}]  # as a save read back by the session


called = []


def record_call(*args):
    called.append(args)


class Crafted:
    def __reduce__(self):
        return record_call, ("code run while loading a backup",)


def test_an_old_pickled_backup_cannot_run_code(backup_db, tmp_path):
    from battle_engine import BattleContext
    legacy = tmp_path / "legacy-backups.db"
    with closing(sqlite3.connect(legacy)) as con, con:
        con.execute("CREATE TABLE backups (id INTEGER PRIMARY KEY AUTOINCREMENT, save_id TEXT NOT NULL, "
                    "saved_on REAL, replaced_on REAL, save_version TEXT, message TEXT, data BLOB NOT NULL)")
        for message, content in (("Level 5", {"user_object": {"n": 5}, "battle": BattleContext(island=1)}),
                                 ("crafted", {"user_object": Crafted()})):
            con.execute("INSERT INTO backups (save_id, message, data) VALUES (?, ?, ?)",
                        ("abc", message, zlib.compress(pickle.dumps(dict(content, message=message)))))
    backup_db.use_backup_database(f"sqlite:///{legacy}")
    save = {"session_id": "session:abc"}
    (crafted_id, _), (level_id, _) = backup_db.list_backups(save)

    assert backup_db.load_backup(save, level_id)["battle"] == BattleContext(island=1)
    with pytest.raises(pickle.UnpicklingError):
        backup_db.load_backup(save, crafted_id)
    assert called == []
