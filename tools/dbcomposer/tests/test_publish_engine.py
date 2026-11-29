#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Офлайн-тесты publish_engine: guess_key, publish_book с подменами, дельта бесполезна/полезна.

БЕЗ сетевых запросов и git-push. Все пути — во временной папке.
"""
import json
import os
import sqlite3
import sys
import tempfile

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

TOOLS_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if TOOLS_DIR not in sys.path:
    sys.path.insert(0, TOOLS_DIR)

import publish_engine
import dbcommon

checks = 0
fails = 0


def check(cond, msg):
    global checks, fails
    checks += 1
    if cond:
        print("  OK: %s" % msg)
    else:
        fails += 1
        print("  FAIL: %s" % msg)


# ======================================================================
# a) guess_key
# ======================================================================
def test_guess_key():
    print("=== a) guess_key ===")
    tmpdir = tempfile.mkdtemp(prefix="guesskey_")

    # Создаём временный versions.json с ключом TestBook
    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {
        "books": {
            "TestBook": {"title": "TestBook", "lang": "rus", "file": "TestBook.db",
                         "version": 3, "url": "https://example.com/t.db",
                         "adopt": False, "auth": "manual"}
        },
        "audio": {}
    }
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    # Подменяем publish_engine.VERSIONS
    old_versions = publish_engine.VERSIONS
    publish_engine.VERSIONS = ver_path

    try:
        # 1) Файл с совпадающим именем
        db_path = os.path.join(tmpdir, "TestBook.db")
        with open(db_path, "wb") as f:
            f.write(b"test")
        result = publish_engine.guess_key(db_path)
        check(result == "TestBook", "TestBook.db → TestBook (got %r)" % result)

        # 2) Чужой файл
        other_path = os.path.join(tmpdir, "OtherBook.db")
        with open(other_path, "wb") as f:
            f.write(b"test")
        result2 = publish_engine.guess_key(other_path)
        check(result2 is None, "OtherBook.db → None (got %r)" % result2)

        # 3) Файл с пробелами/подчёркиваниями в имени (нормализация)
        messy_path = os.path.join(tmpdir, "Test_Book.db")
        with open(messy_path, "wb") as f:
            f.write(b"test")
        result3 = publish_engine.guess_key(messy_path)
        check(result3 == "TestBook", "Test_Book.db → TestBook (got %r)" % result3)

    finally:
        publish_engine.VERSIONS = old_versions


# ======================================================================
# b) publish_book — полный сценарий с подменами
# ======================================================================
def test_publish_book_full():
    print("=== b) publish_book (полный сценарий) ===")
    tmpdir = tempfile.mkdtemp(prefix="pubbook_")

    # Создаём versions.json
    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {
        "books": {
            "TestBook": {
                "title": "TestBook", "lang": "rus", "file": "TestBook.db",
                "version": 3, "url": "https://example.com/old.db",
                "adopt": False, "auth": "manual"
            }
        },
        "audio": {}
    }
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    # Создаём новый .db файл
    new_db = os.path.join(tmpdir, "TestBook.db")
    with open(new_db, "wb") as f:
        f.write(b"x" * 5000)

    # Создаём updates/ для catalog.json
    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    # Пустой каталог — make_catalog его заполнит
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    # Создаём корневой catalog.json
    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT

    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    # Подмена gh_release
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog
    orig_next_tag = publish_engine.gh_release.next_db_tag

    published_releases = []
    uploaded_assets = []

    def mock_next_tag(token, repo):
        return "db-v42"

    def mock_create_release(token, repo, tag, name, body):
        published_releases.append({"tag": tag, "name": name, "body": body})
        return {"id": 999, "tag_name": tag, "html_url": "https://github.com/test/releases/tag/db-v42"}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        uploaded_assets.append({"path": path, "name": name, "size": os.path.getsize(path)})
        return {"id": 100, "name": os.path.basename(path),
                "browser_download_url": "https://github.com/test/asset"}

    def mock_publish_release(token, repo, rid):
        published_releases[-1]["published"] = True

    def mock_publish_catalog(token, path):
        return "https://github.com/test/releases/download/catalog/catalog.json"

    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog
    publish_engine.gh_release.next_db_tag = mock_next_tag

    # Подмена _git_push: просто собираем аргументы
    git_push_calls = []
    orig_git_push = publish_engine._git_push

    def mock_git_push(files, msg):
        git_push_calls.append({"files": files, "msg": msg})

    publish_engine._git_push = mock_git_push

    # Подмена _run_make_catalog: просто копируем entries из версий в каталог
    orig_run_make = publish_engine._run_make_catalog

    def mock_run_make_catalog(log):
        # Просто обновляем каталог с реальными size/sha
        with open(publish_engine.VERSIONS, encoding="utf-8") as f:
            vd = json.load(f)
        import hashlib
        h = hashlib.sha256()
        with open(new_db, "rb") as f:
            h.update(f.read())
        cdata = {"books": [{"key": "TestBook", "size": os.path.getsize(new_db),
                            "sha256": h.hexdigest(), "version": 4}],
                 "audio": [], "apk": {}}
        err = dbcommon.atomic_write_bytes(cat_path,
                                          json.dumps(cdata, ensure_ascii=False, indent=2).encode("utf-8"))
        if err:
            raise RuntimeError(err)
        log("make_catalog: ok")

    publish_engine._run_make_catalog = mock_run_make_catalog

    # Подмена _copy_catalog_root — no-op (файлы уже там)
    def mock_copy_catalog_root():
        pass
    publish_engine._copy_catalog_root = mock_copy_catalog_root

    try:
        log_lines = []
        result = publish_engine.publish_book(
            token="fake_token",
            key="TestBook",
            new_file=new_db,
            notes="Тестовое обновление",
            delta_file="",
            delta_from=0,
            version=None,
            log=log_lines.append,
        )

        # Проверки
        check(result["tag"] == "db-v42", "tag=db-v42 (got %r)" % result.get("tag"))
        check(result["version"] == 4, "version=4 (got %d)" % result.get("version"))
        check(result["size"] == 5000, "size=5000 (got %d)" % result.get("size"))
        check(len(result["sha256"]) == 64, "sha256 64 chars (got %d)" % len(result.get("sha256", "")))
        check(result["delta_url"] == "", "delta_url пустой (got %r)" % result.get("delta_url"))
        check(result["url"] != "", "url непустой (got %r)" % result.get("url"))

        # versions.json обновлён
        with open(ver_path, encoding="utf-8") as f:
            updated_vdata = json.load(f)
        entry = updated_vdata["books"]["TestBook"]
        check(entry["version"] == 4, "versions: version=4")
        check(entry["url"] != "", "versions: url непустой")
        check(entry["notes"] == "Тестовое обновление", "versions: notes ok")
        check("delta" not in entry, "versions: нет ключа delta (delta_file пуст)")
        # Сохраняются посторонние поля
        check(entry.get("adopt") is False, "versions: adopt сохранён False")
        # prev_version
        check(result.get("prev_version") == 3, "prev_version=3 (got %r)" % result.get("prev_version"))

        # Каталог обновлён
        with open(cat_path, encoding="utf-8") as f:
            cat = json.load(f)
        cat_entry = cat["books"][0]
        check(cat_entry["size"] > 0, "catalog: size>0 (got %d)" % cat_entry["size"])
        check(cat_entry["sha256"] != "", "catalog: sha256 непустой")

        # _git_push был вызван
        check(len(git_push_calls) == 1, "git_push вызван 1 раз (got %d)" % len(git_push_calls))
        if git_push_calls:
            check("TestBook" in git_push_calls[0]["msg"], "git msg содержит TestBook")

        check(len(published_releases) == 1, "create_release вызван")
        check(len(uploaded_assets) == 1, "upload_asset вызван 1 раз (только полный файл)")

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# c) Дельта бесполезная (delta больше нового)
# ======================================================================
def test_delta_useless():
    print("=== c) Дельта бесполезная ===")
    tmpdir = tempfile.mkdtemp(prefix="deluseless_")

    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {
        "books": {
            "TestBook": {
                "title": "TestBook", "lang": "rus", "file": "TestBook.db",
                "version": 1, "url": "", "adopt": False
            }
        },
        "audio": {}
    }
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    new_db = os.path.join(tmpdir, "TestBook.db")
    with open(new_db, "wb") as f:
        f.write(b"x" * 1000)

    # Дельта БОЛЬШЕ нового файла → бесполезна
    delta_db = os.path.join(tmpdir, "delta.db")
    with open(delta_db, "wb") as f:
        f.write(b"d" * 2000)  # 2000 > 1000 * 0.98

    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT
    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    orig_next_tag = publish_engine.gh_release.next_db_tag
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog

    def mock_next_tag(token, repo):
        return "db-v1"

    def mock_create_release(token, repo, tag, name, body):
        return {"id": 1, "tag_name": tag}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        return {"id": 1, "name": os.path.basename(path),
                "browser_download_url": "https://gh.com/asset"}

    def mock_publish_release(token, repo, rid):
        pass

    def mock_publish_catalog(token, path):
        return "https://gh.com/catalog.json"

    publish_engine.gh_release.next_db_tag = mock_next_tag
    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog

    git_push_calls = []
    orig_git_push = publish_engine._git_push

    def mock_git_push(files, msg):
        git_push_calls.append({"files": files})

    publish_engine._git_push = mock_git_push

    orig_run_make = publish_engine._run_make_catalog

    def mock_run_make_catalog(log):
        import hashlib
        h = hashlib.sha256()
        with open(new_db, "rb") as f:
            h.update(f.read())
        cdata = {"books": [{"key": "TestBook", "size": os.path.getsize(new_db),
                            "sha256": h.hexdigest(), "version": 2}],
                 "audio": [], "apk": {}}
        err = dbcommon.atomic_write_bytes(cat_path,
                                          json.dumps(cdata, ensure_ascii=False, indent=2).encode("utf-8"))
        if err:
            raise RuntimeError(err)
        log("make_catalog: ok")

    publish_engine._run_make_catalog = mock_run_make_catalog
    publish_engine._copy_catalog_root = lambda: None

    try:
        log_lines = []
        result = publish_engine.publish_book(
            token="fake",
            key="TestBook",
            new_file=new_db,
            notes="delta useless test",
            delta_file=delta_db,
            delta_from=1,
            log=log_lines.append,
        )

        # delta_url пустой
        check(result["delta_url"] == "", "delta_url пустой при бесполезной дельте")

        # В versions.json нет ключа delta
        with open(ver_path, encoding="utf-8") as f:
            updated = json.load(f)
        entry = updated["books"]["TestBook"]
        check("delta" not in entry, "versions: нет ключа delta (бесполезная)")
        check(entry.get("adopt") is False, "versions: adopt сохранён False")

        # В логе есть «бесполезна»
        log_text = " ".join(log_lines)
        check("бесполезна" in log_text, "в логе «бесполезна» (got: %s)" % log_text[:100])

        # Только один ассет (полный файл)
        check(result["size"] == 1000, "size=1000")

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# d) Дельта полезная (меньше 50%)
# ======================================================================
def test_delta_useful():
    print("=== d) Дельта полезная ===")
    tmpdir = tempfile.mkdtemp(prefix="deluseful_")

    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {
        "books": {
            "TestBook": {
                "title": "TestBook", "lang": "rus", "file": "TestBook.db",
                "version": 1, "url": "", "adopt": True
            }
        },
        "audio": {}
    }
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    new_db = os.path.join(tmpdir, "TestBook.db")
    with open(new_db, "wb") as f:
        f.write(b"x" * 1000)

    # Дельта меньше 50% → полезная
    delta_db = os.path.join(tmpdir, "delta.db")
    with open(delta_db, "wb") as f:
        f.write(b"d" * 200)  # 200 < 1000 * 0.98

    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT
    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    orig_next_tag = publish_engine.gh_release.next_db_tag
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog

    def mock_next_tag(token, repo):
        return "db-v5"

    def mock_create_release(token, repo, tag, name, body):
        return {"id": 2, "tag_name": tag}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        return {"id": 2, "name": os.path.basename(path),
                "browser_download_url": "https://gh.com/asset-%s" % os.path.basename(path)}

    def mock_publish_release(token, repo, rid):
        pass

    def mock_publish_catalog(token, path):
        return "https://gh.com/catalog.json"

    publish_engine.gh_release.next_db_tag = mock_next_tag
    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog

    git_push_calls = []
    orig_git_push = publish_engine._git_push

    def mock_git_push(files, msg):
        git_push_calls.append({"files": files})

    publish_engine._git_push = mock_git_push

    orig_run_make = publish_engine._run_make_catalog

    def mock_run_make_catalog(log):
        import hashlib
        h = hashlib.sha256()
        with open(new_db, "rb") as f:
            h.update(f.read())
        cdata = {"books": [{"key": "TestBook", "size": os.path.getsize(new_db),
                            "sha256": h.hexdigest(), "version": 2}],
                 "audio": [], "apk": {}}
        err = dbcommon.atomic_write_bytes(cat_path,
                                          json.dumps(cdata, ensure_ascii=False, indent=2).encode("utf-8"))
        if err:
            raise RuntimeError(err)
        log("make_catalog: ok")

    publish_engine._run_make_catalog = mock_run_make_catalog
    publish_engine._copy_catalog_root = lambda: None

    try:
        log_lines = []
        result = publish_engine.publish_book(
            token="fake",
            key="TestBook",
            new_file=new_db,
            notes="delta useful test",
            delta_file=delta_db,
            delta_from=1,
            log=log_lines.append,
        )

        # delta_url непустой
        check(result["delta_url"] != "", "delta_url непустой при полезной дельте")

        # В versions.json есть ключ delta
        with open(ver_path, encoding="utf-8") as f:
            updated = json.load(f)
        entry = updated["books"]["TestBook"]
        check("delta" in entry, "versions: есть ключ delta (полезная)")
        if "delta" in entry:
            check(entry["delta"]["url"] != "", "delta.url непустой")
            check(entry["delta"]["from"] == 1, "delta.from=1")
        check(entry.get("adopt") is True, "versions: adopt сохранён True")

        # В логе нет «бесполезна»
        log_text = " ".join(log_lines)
        check("бесполезна" not in log_text, "в логе нет «бесполезна»")

        # Два ассета (полный + дельта)
        check(result["size"] == 1000, "size=1000")

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# e) Новая книга (ключ отсутствует в versions.json)
# ======================================================================
def test_publish_book_new():
    print("=== e) publish_book (новая книга) ===")
    tmpdir = tempfile.mkdtemp(prefix="pubnew_")

    # versions.json без ключа NewBook
    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {
        "books": {
            "ExistingBook": {
                "title": "ExistingBook", "lang": "rus", "file": "ExistingBook.db",
                "version": 1, "url": "https://example.com/e.db",
                "adopt": False, "auth": "manual"
            }
        },
        "audio": {}
    }
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    # Новый .db файл
    new_db = os.path.join(tmpdir, "NewBook.db")
    with open(new_db, "wb") as f:
        f.write(b"n" * 3000)

    # updates/ для catalog.json
    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "ExistingBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "ExistingBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT

    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    # Моки gh_release
    orig_next_tag = publish_engine.gh_release.next_db_tag
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog

    def mock_next_tag(token, repo):
        return "db-v99"

    def mock_create_release(token, repo, tag, name, body):
        return {"id": 99, "tag_name": tag}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        return {"id": 200, "name": os.path.basename(path),
                "browser_download_url": "https://gh.com/asset-%s" % os.path.basename(path)}

    def mock_publish_release(token, repo, rid):
        pass

    def mock_publish_catalog(token, path):
        return "https://gh.com/catalog.json"

    publish_engine.gh_release.next_db_tag = mock_next_tag
    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog

    # Моки git_push и make_catalog
    git_push_calls = []
    orig_git_push = publish_engine._git_push

    def mock_git_push(files, msg):
        git_push_calls.append({"files": files, "msg": msg})

    publish_engine._git_push = mock_git_push

    orig_run_make = publish_engine._run_make_catalog

    def mock_run_make_catalog(log):
        import hashlib
        h = hashlib.sha256()
        with open(new_db, "rb") as f:
            h.update(f.read())
        cdata = {"books": [{"key": "ExistingBook", "size": 0, "sha256": ""},
                            {"key": "NewBook", "size": os.path.getsize(new_db),
                             "sha256": h.hexdigest(), "version": 1}],
                  "audio": [], "apk": {}}
        err = dbcommon.atomic_write_bytes(cat_path,
                                          json.dumps(cdata, ensure_ascii=False, indent=2).encode("utf-8"))
        if err:
            raise RuntimeError(err)
        log("make_catalog: ok")

    publish_engine._run_make_catalog = mock_run_make_catalog
    publish_engine._copy_catalog_root = lambda: None

    try:
        log_lines = []
        result = publish_engine.publish_book(
            token="fake",
            key="NewBook",
            new_file=new_db,
            notes="Тест новой книги",
            delta_file="",
            delta_from=0,
            log=log_lines.append,
            title="Новая книга",
            lang="rus",
        )

        # Проверки
        check(result["tag"] == "db-v99", "tag=db-v99 (got %r)" % result.get("tag"))
        check(result["version"] == 1, "version=1 для новой книги (got %d)" % result.get("version"))
        check(result["size"] == 3000, "size=3000 (got %d)" % result.get("size"))
        check(len(result["sha256"]) == 64, "sha256 64 chars")
        check(result["url"] != "", "url непустой (got %r)" % result.get("url"))

        # versions.json: запись создана
        with open(ver_path, encoding="utf-8") as f:
            updated_vdata = json.load(f)
        check("NewBook" in updated_vdata["books"], "NewBook в books")
        entry = updated_vdata["books"]["NewBook"]
        check(entry["version"] == 1, "versions: version=1")
        check(entry["url"] != "", "versions: url непустой")
        check(entry["title"] == "Новая книга", "versions: title=Новая книга (got %r)" % entry.get("title"))
        check(entry["lang"] == "rus", "versions: lang=rus (got %r)" % entry.get("lang"))
        check(entry.get("auth") == "github", "versions: auth=github")

        # Каталог обновлён
        with open(cat_path, encoding="utf-8") as f:
            cat = json.load(f)
        cat_entry = [e for e in cat["books"] if e.get("key") == "NewBook"][0]
        check(cat_entry["size"] == 3000, "catalog: size=3000")
        check(cat_entry["sha256"] != "", "catalog: sha256 непустой")

        # _git_push вызван
        check(len(git_push_calls) == 1, "git_push вызван 1 раз")
        if git_push_calls:
            check("NewBook" in git_push_calls[0]["msg"], "git msg содержит NewBook")

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# e2) Новая книга с delta_file и prev_version == 0 → дельта НЕ публикуется
# ======================================================================
def test_publish_book_new_with_delta():
    print("=== e2) publish_book (новая книга + delta_file, prev_version=0) ===")
    tmpdir = tempfile.mkdtemp(prefix="pubnewdelta_")

    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {"books": {}, "audio": {}}
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    new_db = os.path.join(tmpdir, "NewDeltaBook.db")
    with open(new_db, "wb") as f:
        f.write(b"n" * 3000)

    # Дельта-файл (маленький, но для первой версии он не нужен)
    delta_db = os.path.join(tmpdir, "delta.db")
    with open(delta_db, "wb") as f:
        f.write(b"d" * 200)

    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [], "audio": [], "apk": {}}, f)

    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [], "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT
    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    orig_next_tag = publish_engine.gh_release.next_db_tag
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog

    def mock_next_tag(token, repo):
        return "db-v10"

    def mock_create_release(token, repo, tag, name, body):
        return {"id": 10, "tag_name": tag}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        return {"id": 300, "name": os.path.basename(path),
                "browser_download_url": "https://gh.com/asset-%s" % os.path.basename(path)}

    def mock_publish_release(token, repo, rid):
        pass

    def mock_publish_catalog(token, path):
        return "https://gh.com/catalog.json"

    publish_engine.gh_release.next_db_tag = mock_next_tag
    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog

    git_push_calls = []
    orig_git_push = publish_engine._git_push

    def mock_git_push(files, msg):
        git_push_calls.append({"files": files, "msg": msg})

    publish_engine._git_push = mock_git_push

    orig_run_make = publish_engine._run_make_catalog

    def mock_run_make_catalog(log):
        import hashlib
        h = hashlib.sha256()
        with open(new_db, "rb") as f:
            h.update(f.read())
        cdata = {"books": [{"key": "NewDeltaBook", "size": os.path.getsize(new_db),
                            "sha256": h.hexdigest(), "version": 1}],
                 "audio": [], "apk": {}}
        err = dbcommon.atomic_write_bytes(cat_path,
                                          json.dumps(cdata, ensure_ascii=False, indent=2).encode("utf-8"))
        if err:
            raise RuntimeError(err)
        log("make_catalog: ok")

    publish_engine._run_make_catalog = mock_run_make_catalog
    publish_engine._copy_catalog_root = lambda: None

    try:
        log_lines = []
        result = publish_engine.publish_book(
            token="fake",
            key="NewDeltaBook",
            new_file=new_db,
            notes="новая книга с дельтой",
            delta_file=delta_db,
            delta_from=0,
            log=log_lines.append,
            title="Новая книга с дельтой",
            lang="rus",
        )

        # delta_url должен быть пустым (первая публикация)
        check(result["delta_url"] == "", "delta_url пустой при prev_version=0 (got %r)" % result.get("delta_url"))

        # В versions.json нет ключа delta
        with open(ver_path, encoding="utf-8") as f:
            updated = json.load(f)
        entry = updated["books"]["NewDeltaBook"]
        check("delta" not in entry, "versions: нет ключа delta (первая публикация)")

        # В логе есть «первая публикация — дельта не нужна»
        log_text = " ".join(log_lines)
        check("первая публикация — дельта не нужна" in log_text,
              "в логе «первая публикация — дельта не нужна» (got: %s)" % log_text[:120])

        # Только один ассет (полный файл)
        check(result["size"] == 3000, "size=3000")

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# e3) Новая книга в секции audio
# ======================================================================
def test_publish_book_new_audio():
    print("=== e3) publish_book (новая книга, sec=audio) ===")
    tmpdir = tempfile.mkdtemp(prefix="pubnewaudio_")

    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {"books": {}, "audio": {}}
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    new_audio = os.path.join(tmpdir, "NewAudioBook.mp3")
    with open(new_audio, "wb") as f:
        f.write(b"a" * 2000)

    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [], "audio": [], "apk": {}}, f)

    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [], "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT
    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    orig_next_tag = publish_engine.gh_release.next_db_tag
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog

    def mock_next_tag(token, repo):
        return "db-v20"

    def mock_create_release(token, repo, tag, name, body):
        return {"id": 20, "tag_name": tag}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        return {"id": 400, "name": os.path.basename(path),
                "browser_download_url": "https://gh.com/asset-%s" % os.path.basename(path)}

    def mock_publish_release(token, repo, rid):
        pass

    def mock_publish_catalog(token, path):
        return "https://gh.com/catalog.json"

    publish_engine.gh_release.next_db_tag = mock_next_tag
    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog

    git_push_calls = []
    orig_git_push = publish_engine._git_push

    def mock_git_push(files, msg):
        git_push_calls.append({"files": files, "msg": msg})

    publish_engine._git_push = mock_git_push

    orig_run_make = publish_engine._run_make_catalog

    def mock_run_make_catalog(log):
        import hashlib
        h = hashlib.sha256()
        with open(new_audio, "rb") as f:
            h.update(f.read())
        cdata = {"books": [], "audio": [{"key": "NewAudioBook", "size": os.path.getsize(new_audio),
                                         "sha256": h.hexdigest(), "version": 1}],
                 "apk": {}}
        err = dbcommon.atomic_write_bytes(cat_path,
                                          json.dumps(cdata, ensure_ascii=False, indent=2).encode("utf-8"))
        if err:
            raise RuntimeError(err)
        log("make_catalog: ok")

    publish_engine._run_make_catalog = mock_run_make_catalog
    publish_engine._copy_catalog_root = lambda: None

    try:
        log_lines = []
        result = publish_engine.publish_book(
            token="fake",
            key="NewAudioBook",
            new_file=new_audio,
            notes="новая аудиокнига",
            delta_file="",
            delta_from=0,
            log=log_lines.append,
            title="Новая аудиокнига",
            lang="rus",
            sec="audio",
        )

        # Проверки
        check(result["version"] == 1, "version=1 для новой книги (got %d)" % result.get("version"))
        check(result["url"] != "", "url непустой")

        # Запись в versions.json в секции audio
        with open(ver_path, encoding="utf-8") as f:
            updated_vdata = json.load(f)
        check("NewAudioBook" in updated_vdata["audio"], "NewAudioBook в audio")
        check("NewAudioBook" not in updated_vdata["books"], "NewAudioBook НЕ в books")
        entry = updated_vdata["audio"]["NewAudioBook"]
        check(entry["version"] == 1, "versions: version=1 в audio")
        check(entry["title"] == "Новая аудиокнига", "versions: title ok (got %r)" % entry.get("title"))

        # Каталог обновлён
        with open(cat_path, encoding="utf-8") as f:
            cat = json.load(f)
        cat_entry = [e for e in cat["audio"] if e.get("key") == "NewAudioBook"]
        check(len(cat_entry) == 1, "catalog: запись NewAudioBook в audio")
        if cat_entry:
            check(cat_entry[0]["size"] == 2000, "catalog: size=2000")

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# f) Новая книга без title → PublishError
# ======================================================================
def test_publish_book_new_no_title():
    print("=== f) publish_book (новая книга, нет title) ===")
    tmpdir = tempfile.mkdtemp(prefix="pubnewnotit_")

    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {"books": {}, "audio": {}}
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    new_db = os.path.join(tmpdir, "NoTitleBook.db")
    with open(new_db, "wb") as f:
        f.write(b"t" * 100)

    old_versions = publish_engine.VERSIONS
    publish_engine.VERSIONS = ver_path

    try:
        try:
            publish_engine.publish_book(
                token="fake",
                key="NoTitleBook",
                new_file=new_db,
                notes="",
                title=None,
                log=lambda x: None,
            )
            check(False, "должна быть PublishError при title=None")
        except publish_engine.PublishError as e:
            check("нужно название" in str(e),
                  "PublishError: «для новой книги нужно название» (got %r)" % str(e))
    finally:
        publish_engine.VERSIONS = old_versions


# ======================================================================
# g) Дельта отключается при смене состава книг или обложек
# ======================================================================
def test_delta_disabled_by_composition_change():
    print("=== g) Дельта отключается при смене состава/обложек ===")
    tmpdir = tempfile.mkdtemp(prefix="delcomp_")

    # Создаём old и new базы с разными обложками (но одинаковым составом книг)
    old_db = os.path.join(tmpdir, "old.db")
    new_db = os.path.join(tmpdir, "new.db")
    delta_db = os.path.join(tmpdir, "delta.db")

    def _make_db(path, cover_content):
        con = sqlite3.connect(path)
        try:
            con.execute("CREATE TABLE books(_id INTEGER PRIMARY KEY, sort INTEGER, "
                        "author TEXT, title TEXT, desc TEXT, type TEXT, "
                        "levels INTEGER, hasSanskrit INTEGER, hasPurport INTEGER, "
                        "hasColorStructure INTEGER, isSongBook INTEGER, "
                        "text_size INTEGER, purport_size INTEGER, "
                        "text_begin_raw TEXT, text_end_raw TEXT, "
                        "web_abbrev TEXT, compare_code TEXT, "
                        "issue TEXT, isSimple INTEGER)")
            con.execute("INSERT INTO books(_id,sort,type) VALUES (1,1,'SCC')")
            con.execute("CREATE TABLE covers(book_id INTEGER, image_id TEXT)")
            con.execute("CREATE TABLE images(image_id TEXT PRIMARY KEY, content BLOB)")
            if cover_content is not None:
                con.execute("INSERT INTO images(image_id,content) VALUES (?,?)",
                            ("COVER1", cover_content))
                con.execute("INSERT INTO covers(book_id,image_id) VALUES (?,?)",
                            (1, "COVER1"))
            con.commit()
        finally:
            con.close()

    _make_db(old_db, b"old_cover_bytes")
    _make_db(new_db, b"new_cover_bytes")

    # Дельта маленькая (полезная по размеру)
    with open(delta_db, "wb") as f:
        f.write(b"d" * 200)

    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {
        "books": {
            "TestBook": {
                "title": "TestBook", "lang": "rus", "file": "TestBook.db",
                "version": 1, "url": "", "adopt": False
            }
        },
        "audio": {}
    }
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)
    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT
    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    # Моки gh_release
    orig_next_tag = publish_engine.gh_release.next_db_tag
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog

    def mock_next_tag(token, repo):
        return "db-v1"

    def mock_create_release(token, repo, tag, name, body):
        return {"id": 1, "tag_name": tag}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        return {"id": 1, "name": os.path.basename(path),
                "browser_download_url": "https://gh.com/asset"}

    def mock_publish_release(token, repo, rid):
        pass

    def mock_publish_catalog(token, path):
        return "https://gh.com/catalog.json"

    publish_engine.gh_release.next_db_tag = mock_next_tag
    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog

    git_push_calls = []
    orig_git_push = publish_engine._git_push

    def mock_git_push(files, msg):
        git_push_calls.append({"files": files})

    publish_engine._git_push = mock_git_push

    orig_run_make = publish_engine._run_make_catalog

    def mock_run_make_catalog(log):
        import hashlib
        h = hashlib.sha256()
        with open(new_db, "rb") as f:
            h.update(f.read())
        cdata = {"books": [{"key": "TestBook", "size": os.path.getsize(new_db),
                            "sha256": h.hexdigest(), "version": 2}],
                 "audio": [], "apk": {}}
        err = dbcommon.atomic_write_bytes(cat_path,
                                          json.dumps(cdata, ensure_ascii=False, indent=2).encode("utf-8"))
        if err:
            raise RuntimeError(err)
        log("make_catalog: ok")

    publish_engine._run_make_catalog = mock_run_make_catalog
    publish_engine._copy_catalog_root = lambda: None

    try:
        log_lines = []
        result = publish_engine.publish_book(
            token="fake",
            key="TestBook",
            new_file=new_db,
            notes="composition change test",
            delta_file=delta_db,
            delta_from=1,
            log=log_lines.append,
            old_file=old_db,
        )

        # delta_url пустой (состав изменился)
        check(result["delta_url"] == "",
              "delta_url пустой при смене обложки (got %r)" % result.get("delta_url"))

        # В versions.json нет ключа delta
        with open(ver_path, encoding="utf-8") as f:
            updated = json.load(f)
        entry = updated["books"]["TestBook"]
        check("delta" not in entry, "versions: нет ключа delta (состав изменился)")

        # В логе есть «состав книг/обложки изменились»
        log_text = " ".join(log_lines)
        check("состав книг/обложки изменились" in log_text,
              "в логе «состав книг/обложки изменились» (got: %s)" % log_text[:120])

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# h) Одинаковые базы — дельта по размеру
# ======================================================================
def test_delta_size_based_unchanged():
    print("=== h) Одинаковые базы — дельта по размеру ===")
    tmpdir = tempfile.mkdtemp(prefix="delsize_")

    # Старая и новая базы идентичны
    old_db = os.path.join(tmpdir, "old.db")
    new_db = os.path.join(tmpdir, "new.db")
    delta_db = os.path.join(tmpdir, "delta.db")

    def _make_db(path):
        con = sqlite3.connect(path)
        try:
            con.execute("CREATE TABLE books(_id INTEGER PRIMARY KEY, sort INTEGER, "
                        "author TEXT, title TEXT, desc TEXT, type TEXT, "
                        "levels INTEGER, hasSanskrit INTEGER, hasPurport INTEGER, "
                        "hasColorStructure INTEGER, isSongBook INTEGER, "
                        "text_size INTEGER, purport_size INTEGER, "
                        "text_begin_raw TEXT, text_end_raw TEXT, "
                        "web_abbrev TEXT, compare_code TEXT, "
                        "issue TEXT, isSimple INTEGER)")
            con.execute("INSERT INTO books(_id,sort,type) VALUES (1,1,'SCC')")
            con.execute("CREATE TABLE covers(book_id INTEGER, image_id TEXT)")
            con.execute("CREATE TABLE images(image_id TEXT PRIMARY KEY, content BLOB)")
            con.execute("INSERT INTO images(image_id,content) VALUES (?,?)",
                        ("COVER1", b"same_cover"))
            con.execute("INSERT INTO covers(book_id,image_id) VALUES (?,?)",
                        (1, "COVER1"))
            con.commit()
        finally:
            con.close()

    _make_db(old_db)
    _make_db(new_db)

    # Дельта маленькая (полезная по размеру < 98%)
    with open(delta_db, "wb") as f:
        f.write(b"d" * 200)

    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {
        "books": {
            "TestBook": {
                "title": "TestBook", "lang": "rus", "file": "TestBook.db",
                "version": 1, "url": "", "adopt": False
            }
        },
        "audio": {}
    }
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)
    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 0, "sha256": ""}],
                    "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT
    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    orig_next_tag = publish_engine.gh_release.next_db_tag
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog

    def mock_next_tag(token, repo):
        return "db-v2"

    def mock_create_release(token, repo, tag, name, body):
        return {"id": 2, "tag_name": tag}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        return {"id": 2, "name": os.path.basename(path),
                "browser_download_url": "https://gh.com/asset-%s" % os.path.basename(path)}

    def mock_publish_release(token, repo, rid):
        pass

    def mock_publish_catalog(token, path):
        return "https://gh.com/catalog.json"

    publish_engine.gh_release.next_db_tag = mock_next_tag
    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog

    git_push_calls = []
    orig_git_push = publish_engine._git_push

    def mock_git_push(files, msg):
        git_push_calls.append({"files": files})

    publish_engine._git_push = mock_git_push

    orig_run_make = publish_engine._run_make_catalog

    def mock_run_make_catalog(log):
        import hashlib
        h = hashlib.sha256()
        with open(new_db, "rb") as f:
            h.update(f.read())
        cdata = {"books": [{"key": "TestBook", "size": os.path.getsize(new_db),
                            "sha256": h.hexdigest(), "version": 2}],
                 "audio": [], "apk": {}}
        err = dbcommon.atomic_write_bytes(cat_path,
                                          json.dumps(cdata, ensure_ascii=False, indent=2).encode("utf-8"))
        if err:
            raise RuntimeError(err)
        log("make_catalog: ok")

    publish_engine._run_make_catalog = mock_run_make_catalog
    publish_engine._copy_catalog_root = lambda: None

    try:
        log_lines = []
        result = publish_engine.publish_book(
            token="fake",
            key="TestBook",
            new_file=new_db,
            notes="size-based delta test",
            delta_file=delta_db,
            delta_from=1,
            log=log_lines.append,
            old_file=old_db,
        )

        # delta_url НЕ пустой (состав не изменился, дельта по размеру полезна)
        check(result["delta_url"] != "",
              "delta_url непустой (состав не изменился, дельта полезна по размеру)")

        # В versions.json есть ключ delta
        with open(ver_path, encoding="utf-8") as f:
            updated = json.load(f)
        entry = updated["books"]["TestBook"]
        check("delta" in entry, "versions: есть ключ delta (состав не изменился)")

        # В логе нет «состав изменился»
        log_text = " ".join(log_lines)
        check("состав книг/обложки изменились" not in log_text,
              "в логе нет «состав изменился»")

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# h2) Одинаковый sha256 — публикация запрещена
# ======================================================================
def test_publish_same_file_rejected():
    print("=== h2) Одинаковый sha256 — публикация запрещена ===")
    tmpdir = tempfile.mkdtemp(prefix="pubsame_")

    ver_path = os.path.join(tmpdir, "versions.json")
    vdata = {
        "books": {
            "TestBook": {
                "title": "TestBook", "lang": "rus", "file": "TestBook.db",
                "version": 3, "url": "https://example.com/old.db",
                "adopt": False, "auth": "manual"
            }
        },
        "audio": {}
    }
    with open(ver_path, "w", encoding="utf-8") as f:
        json.dump(vdata, f)

    # Файл с фиксированным содержимым
    new_db = os.path.join(tmpdir, "TestBook.db")
    with open(new_db, "wb") as f:
        f.write(b"x" * 5000)

    # Вычисляем sha256 файла
    import hashlib
    h = hashlib.sha256()
    with open(new_db, "rb") as f:
        h.update(f.read())
    file_sha = h.hexdigest()

    # catalog.json с НЕПУСТЫМ sha256, равным sha файла
    updates_dir = os.path.join(tmpdir, "updates")
    os.makedirs(updates_dir, exist_ok=True)
    cat_path = os.path.join(updates_dir, "catalog.json")
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 5000, "sha256": file_sha}],
                    "audio": [], "apk": {}}, f)

    root_cat = os.path.join(tmpdir, "catalog.json")
    with open(root_cat, "w", encoding="utf-8") as f:
        json.dump({"books": [{"key": "TestBook", "size": 5000, "sha256": file_sha}],
                    "audio": [], "apk": {}}, f)

    old_versions = publish_engine.VERSIONS
    old_catalog = publish_engine.CATALOG
    old_root_catalog = publish_engine.ROOT_CATALOG
    old_root = publish_engine.ROOT

    publish_engine.VERSIONS = ver_path
    publish_engine.CATALOG = cat_path
    publish_engine.ROOT_CATALOG = root_cat
    publish_engine.ROOT = tmpdir

    orig_next_tag = publish_engine.gh_release.next_db_tag
    orig_create = publish_engine.gh_release.create_release
    orig_upload = publish_engine.gh_release.upload_asset
    orig_publish = publish_engine.gh_release.publish_release
    orig_publish_catalog = publish_engine.gh_release.publish_catalog

    def mock_next_tag(token, repo):
        return "db-v42"

    def mock_create_release(token, repo, tag, name, body):
        return {"id": 999, "tag_name": tag}

    def mock_upload_asset(token, repo, rid, path, name="", ctype="application/octet-stream"):
        return {"id": 100, "name": os.path.basename(path)}

    def mock_publish_release(token, repo, rid):
        pass

    def mock_publish_catalog(token, path):
        return "https://github.com/test/catalog.json"

    publish_engine.gh_release.next_db_tag = mock_next_tag
    publish_engine.gh_release.create_release = mock_create_release
    publish_engine.gh_release.upload_asset = mock_upload_asset
    publish_engine.gh_release.publish_release = mock_publish_release
    publish_engine.gh_release.publish_catalog = mock_publish_catalog

    orig_git_push = publish_engine._git_push
    publish_engine._git_push = lambda files, msg: None

    orig_run_make = publish_engine._run_make_catalog
    publish_engine._run_make_catalog = lambda log: None
    publish_engine._copy_catalog_root = lambda: None

    try:
        log_lines = []
        try:
            publish_engine.publish_book(
                token="t",
                key="TestBook",
                new_file=new_db,
                notes="",
                log=log_lines.append,
            )
            check(False, "FAIL: ожидалась PublishError")
        except publish_engine.PublishError as e:
            check("не изменился" in str(e),
                  "PublishError: «не изменился» (got %r)" % str(e))
            print("OK: отказ при неизменном файле")

    finally:
        publish_engine.VERSIONS = old_versions
        publish_engine.CATALOG = old_catalog
        publish_engine.ROOT_CATALOG = old_root_catalog
        publish_engine.ROOT = old_root
        publish_engine.gh_release.next_db_tag = orig_next_tag
        publish_engine.gh_release.create_release = orig_create
        publish_engine.gh_release.upload_asset = orig_upload
        publish_engine.gh_release.publish_release = orig_publish
        publish_engine.gh_release.publish_catalog = orig_publish_catalog
        publish_engine._git_push = orig_git_push
        publish_engine._run_make_catalog = orig_run_make
        publish_engine._copy_catalog_root = lambda: None


# ======================================================================
# i) books_count
# ======================================================================
def test_books_count():
    print("=== i) books_count ===")
    tmpdir = tempfile.mkdtemp(prefix="bookscount_")

    def _make_db(path, n_books):
        con = sqlite3.connect(path)
        try:
            con.execute("CREATE TABLE books(_id INTEGER PRIMARY KEY, sort INTEGER, "
                        "author TEXT, title TEXT, desc TEXT, type TEXT, "
                        "levels INTEGER, hasSanskrit INTEGER, hasPurport INTEGER, "
                        "hasColorStructure INTEGER, isSongBook INTEGER, "
                        "text_size INTEGER, purport_size INTEGER, "
                        "text_begin_raw TEXT, text_end_raw TEXT, "
                        "web_abbrev TEXT, compare_code TEXT, "
                        "issue TEXT, isSimple INTEGER)")
            for i in range(1, n_books + 1):
                con.execute("INSERT INTO books(_id,sort,type) VALUES (?,?,?)",
                            (i, i, 'SCC'))
            con.commit()
        finally:
            con.close()

    # 0 книг
    db0 = os.path.join(tmpdir, "zero.db")
    _make_db(db0, 0)
    check(publish_engine.books_count(db0) == 0, "0 книг → 0")

    # 1 книга
    db1 = os.path.join(tmpdir, "one.db")
    _make_db(db1, 1)
    check(publish_engine.books_count(db1) == 1, "1 книга → 1")

    # 3 книги
    db3 = os.path.join(tmpdir, "three.db")
    _make_db(db3, 3)
    check(publish_engine.books_count(db3) == 3, "3 книги → 3")

    # несуществующий файл
    check(publish_engine.books_count("/nonexistent.db") == 0,
          "несуществующий файл → 0")

    # обычный файл не как база
    bad = os.path.join(tmpdir, "notadb.txt")
    with open(bad, "w") as f:
        f.write("hello")
    check(publish_engine.books_count(bad) == 0,
          "не база → 0")


    # обычный файл не как база
    bad = os.path.join(tmpdir, "notadb.txt")
    with open(bad, "w") as f:
        f.write("hello")
    check(publish_engine.books_count(bad) == 0,
          "не база → 0")


# ======================================================================
# j) merge_dbs
# ======================================================================
def test_merge_dbs():
    print("=== j) merge_dbs ===")
    tmpdir = tempfile.mkdtemp(prefix="mergedbs_")

    def _make_db(path, books, covers=None):
        """books: [(book_id, title, type)]."""
        con = sqlite3.connect(path)
        try:
            con.execute("CREATE TABLE books(_id INTEGER PRIMARY KEY, sort INTEGER, "
                        "author TEXT, title TEXT, desc TEXT, type TEXT, "
                        "levels INTEGER, hasSanskrit INTEGER, hasPurport INTEGER, "
                        "hasColorStructure INTEGER, isSongBook INTEGER, "
                        "text_size INTEGER, purport_size INTEGER, "
                        "text_begin_raw TEXT, text_end_raw TEXT, "
                        "web_abbrev TEXT, compare_code TEXT, "
                        "issue TEXT, isSimple INTEGER)")
            for bid, title, btype in books:
                con.execute("INSERT INTO books(_id,sort,title,type) VALUES (?,?,?,?)",
                            (bid, bid, title, btype))
            # Полные пустые таблицы для recompose.build (DDL копируется из источника)
            con.execute("CREATE TABLE chapters(_id INTEGER PRIMARY KEY, book_id INTEGER, "
                        "song TEXT, number TEXT, title TEXT)")
            con.execute("CREATE TABLE songs(_id INTEGER PRIMARY KEY, book_id INTEGER, "
                        "song TEXT, songname TEXT, sort INTEGER)")
            con.execute("CREATE TABLE textnums(_id INTEGER PRIMARY KEY, book_id INTEGER, "
                        "song TEXT, ch_no TEXT, txt_no TEXT, preview TEXT)")
            con.execute("CREATE TABLE texts(_id INTEGER PRIMARY KEY, sanskrit TEXT, "
                        "translit TEXT, translit_srch TEXT, transl1 TEXT, transl2 TEXT, comment TEXT)")
            con.execute("CREATE TABLE image_nums(_id INTEGER PRIMARY KEY, bid INTEGER, "
                        "sid TEXT, cid TEXT, tnum TEXT, text_id INTEGER, image_id TEXT, "
                        "type TEXT, desc TEXT, kind TEXT)")
            con.execute("CREATE TABLE images(image_id TEXT PRIMARY KEY, content BLOB)")
            con.execute("CREATE TABLE textrefs(_id INTEGER PRIMARY KEY, text_id INTEGER, "
                        "ref_type TEXT, ref_id TEXT)")
            if covers:
                con.execute("CREATE TABLE covers(book_id INTEGER, image_id TEXT)")
                for book_id, sha_bytes in covers:
                    con.execute("INSERT INTO images(image_id,content) VALUES (?,?)",
                                ("C%d" % book_id, sha_bytes))
                    con.execute("INSERT INTO covers(book_id,image_id) VALUES (?,?)",
                                (book_id, "C%d" % book_id))
            con.commit()
        finally:
            con.close()

    # 1) Старая: 1 книга типа AA. Новая: 1 книга типа BB → merged: 2 книги (AA, BB)
    old_db = os.path.join(tmpdir, "old.db")
    new_db = os.path.join(tmpdir, "new.db")
    merged_db = os.path.join(tmpdir, "merged.db")
    _make_db(old_db, [(1, "BookAA", "AA")])
    _make_db(new_db, [(1, "BookBB", "BB")])

    result = publish_engine.merge_dbs(old_db, new_db, merged_db, log=lambda x: None)
    out_path, old_count, new_count, result_count = result
    check(out_path == merged_db, "merge_dbs вернул out_path")
    check(old_count == 1, "old_count=1 (got %d)" % old_count)
    check(new_count == 1, "new_count=1 (got %d)" % new_count)
    check(result_count == 2, "result_count=2 (AA+BB) (got %d)" % result_count)

    # Проверка порядка: AA первый, BB второй
    con = sqlite3.connect("file:%s?mode=ro" % merged_db, uri=True)
    rows = con.execute("SELECT _id, title, type FROM books ORDER BY _id").fetchall()
    con.close()
    check(len(rows) == 2, "merged содержит 2 книги")
    if len(rows) >= 2:
        check(rows[0][2] == "AA", "первая книга типа AA (got %r)" % rows[0][2])
        check(rows[1][2] == "BB", "вторая книга типа BB (got %r)" % rows[1][2])

    # 2) Старая: 1 книга типа AA. Новая: 1 книга типа AA → замена → merged: 1 книга (новая версия)
    old_db2 = os.path.join(tmpdir, "old2.db")
    new_db2 = os.path.join(tmpdir, "new2.db")
    merged_db2 = os.path.join(tmpdir, "merged2.db")
    _make_db(old_db2, [(1, "OldAA", "AA")])
    _make_db(new_db2, [(2, "NewAA", "AA")])

    result2 = publish_engine.merge_dbs(old_db2, new_db2, merged_db2, log=lambda x: None)
    _, oc2, nc2, rc2 = result2
    check(oc2 == 1, "old_count=1 (got %d)" % oc2)
    check(nc2 == 1, "new_count=1 (got %d)" % nc2)
    check(rc2 == 1, "result_count=1 (замена) (got %d)" % rc2)

    con2 = sqlite3.connect("file:%s?mode=ro" % merged_db2, uri=True)
    rows2 = con2.execute("SELECT _id, title, type FROM books ORDER BY _id").fetchall()
    con2.close()
    check(len(rows2) == 1, "merged содержит 1 книгу (замена)")
    if rows2:
        check(rows2[0][1] == "NewAA", "заменена на NewAA (got %r)" % rows2[0][1])


# ======================================================================
# k) _db_composition_changed — добавление книги
# ======================================================================
def test_db_composition_changed_addition():
    print("=== k) _db_composition_changed (добавление книги) ===")
    tmpdir = tempfile.mkdtemp(prefix="compchg_")

    def _make_db(path, books, covers=None):
        """books: [(book_id, type)]. covers: [(book_id, sha_bytes)]."""
        con = sqlite3.connect(path)
        try:
            con.execute("CREATE TABLE books(_id INTEGER PRIMARY KEY, sort INTEGER, "
                        "author TEXT, title TEXT, desc TEXT, type TEXT, "
                        "levels INTEGER, hasSanskrit INTEGER, hasPurport INTEGER, "
                        "hasColorStructure INTEGER, isSongBook INTEGER, "
                        "text_size INTEGER, purport_size INTEGER, "
                        "text_begin_raw TEXT, text_end_raw TEXT, "
                        "web_abbrev TEXT, compare_code TEXT, "
                        "issue TEXT, isSimple INTEGER)")
            for bid, btype in books:
                con.execute("INSERT INTO books(_id,sort,type) VALUES (?,?,?)",
                            (bid, bid, btype))
            if covers:
                con.execute("CREATE TABLE covers(book_id INTEGER, image_id TEXT)")
                con.execute("CREATE TABLE images(image_id TEXT PRIMARY KEY, content BLOB)")
                for book_id, sha_bytes in covers:
                    con.execute("INSERT INTO images(image_id,content) VALUES (?,?)",
                                ("C%d" % book_id, sha_bytes))
                    con.execute("INSERT INTO covers(book_id,image_id) VALUES (?,?)",
                                (book_id, "C%d" % book_id))
            con.commit()
        finally:
            con.close()

    # 1) Старая [AA], новая [AA, BB] → False (дельта разрешена — добавление)
    old_db = os.path.join(tmpdir, "old.db")
    new_db = os.path.join(tmpdir, "new.db")
    _make_db(old_db, [(1, "AA")])
    _make_db(new_db, [(1, "AA"), (2, "BB")])
    changed = publish_engine._db_composition_changed(old_db, new_db)
    check(changed is False, "добавление книги: False (дельта разрешена)")

    # 2) Старая [AA, BB], новая [AA] → True (удаление книги)
    old_db2 = os.path.join(tmpdir, "old2.db")
    new_db2 = os.path.join(tmpdir, "new2.db")
    _make_db(old_db2, [(1, "AA"), (2, "BB")])
    _make_db(new_db2, [(1, "AA")])
    changed2 = publish_engine._db_composition_changed(old_db2, new_db2)
    check(changed2 is True, "удаление книги: True (дельта запрещена)")

    # 3) Старая [AA], новая [AA] — обложка изменилась → True
    old_db3 = os.path.join(tmpdir, "old3.db")
    new_db3 = os.path.join(tmpdir, "new3.db")
    _make_db(old_db3, [(1, "AA")], covers=[(1, b"old_cover")])
    _make_db(new_db3, [(1, "AA")], covers=[(1, b"new_cover")])
    changed3 = publish_engine._db_composition_changed(old_db3, new_db3)
    check(changed3 is True, "смена обложки: True")

    # 4) Старая [AA], новая [AA] — обложка не изменилась → False
    old_db4 = os.path.join(tmpdir, "old4.db")
    new_db4 = os.path.join(tmpdir, "new4.db")
    _make_db(old_db4, [(1, "AA")], covers=[(1, b"same_cover")])
    _make_db(new_db4, [(1, "AA")], covers=[(1, b"same_cover")])
    changed4 = publish_engine._db_composition_changed(old_db4, new_db4)
    check(changed4 is False, "без изменений: False")

    # 5) Старая [AA] без обложки, новая [AA] с обложкой → True (добавление)
    old_db5 = os.path.join(tmpdir, "old5.db")
    new_db5 = os.path.join(tmpdir, "new5.db")
    _make_db(old_db5, [(1, "AA")])
    _make_db(new_db5, [(1, "AA")], covers=[(1, b"new_cover")])
    changed5 = publish_engine._db_composition_changed(old_db5, new_db5)
    check(changed5 is True, "добавление обложки: True")


# ======================================================================
# l) delta_unsafe — координаты стихов
# ======================================================================
def test_delta_unsafe():
    print("=== l) delta_unsafe ===")
    tmpdir = tempfile.mkdtemp(prefix="deltaunsafe_")

    def _make_db(path, books, textnums_rows=None):
        """books: [(book_id, type)]. textnums_rows: [(song, ch_no, txt_no)]."""
        con = sqlite3.connect(path)
        try:
            con.execute("CREATE TABLE books(_id INTEGER PRIMARY KEY, sort INTEGER, "
                        "author TEXT, title TEXT, desc TEXT, type TEXT, "
                        "levels INTEGER, hasSanskrit INTEGER, hasPurport INTEGER, "
                        "hasColorStructure INTEGER, isSongBook INTEGER, "
                        "text_size INTEGER, purport_size INTEGER, "
                        "text_begin_raw TEXT, text_end_raw TEXT, "
                        "web_abbrev TEXT, compare_code TEXT, "
                        "issue TEXT, isSimple INTEGER)")
            for bid, btype in books:
                con.execute("INSERT INTO books(_id,sort,type) VALUES (?,?,?)",
                            (bid, bid, btype))
            con.execute("CREATE TABLE textnums(_id INTEGER PRIMARY KEY, book_id INTEGER, "
                        "song TEXT, ch_no TEXT, txt_no TEXT, preview TEXT)")
            if textnums_rows:
                for i, (song, ch_no, txt_no) in enumerate(textnums_rows, 1):
                    con.execute("INSERT INTO textnums(_id,book_id,song,ch_no,txt_no,preview) "
                                "VALUES (?,?,?,?,?,?)",
                                (i, 1, song, ch_no, txt_no, "preview_%s" % i))
            con.commit()
        finally:
            con.close()

    # (а) одинаковые координаты → False
    old_a = os.path.join(tmpdir, "old_a.db")
    new_a = os.path.join(tmpdir, "new_a.db")
    _make_db(old_a, [(1, "SCC")], textnums_rows=[("1", "3", "1"), ("1", "4", "1")])
    _make_db(new_a, [(1, "SCC")], textnums_rows=[("1", "3", "1"), ("1", "4", "1")])
    safe_a, reason_a = publish_engine.delta_unsafe(old_a, new_a)
    check(safe_a is False, "(а) одинаковые координаты → False (reason=%r)" % reason_a)

    # (б) new содержит "0" вместо "1" (txt_no changed) → True
    old_b = os.path.join(tmpdir, "old_b.db")
    new_b = os.path.join(tmpdir, "new_b.db")
    _make_db(old_b, [(1, "SCC")], textnums_rows=[("1", "3", "1"), ("1", "4", "1")])
    _make_db(new_b, [(1, "SCC")], textnums_rows=[("1", "3", "0"), ("1", "4", "1")])
    safe_b, reason_b = publish_engine.delta_unsafe(old_b, new_b)
    check(safe_b is True, "(б) txt_no 1→0 → True (reason=%r)" % reason_b)

    # (в) new добавляет координату → False (штатное добавление лекций, дельта умеет)
    old_c = os.path.join(tmpdir, "old_c.db")
    new_c = os.path.join(tmpdir, "new_c.db")
    _make_db(old_c, [(1, "SCC")], textnums_rows=[("1", "3", "1")])
    _make_db(new_c, [(1, "SCC")], textnums_rows=[("1", "3", "1"), ("1", "5", "1")])
    safe_c, reason_c = publish_engine.delta_unsafe(old_c, new_c)
    check(safe_c is False, "(в) добавление координаты → False (reason=%r)" % reason_c)


# ======================================================================
# main
# ======================================================================
def main():
    test_guess_key()
    test_publish_book_full()
    test_delta_useless()
    test_delta_useful()
    test_publish_book_new()
    test_publish_book_new_with_delta()
    test_publish_book_new_audio()
    test_publish_book_new_no_title()
    test_delta_disabled_by_composition_change()
    test_delta_size_based_unchanged()
    test_publish_same_file_rejected()
    test_books_count()
    test_merge_dbs()
    test_db_composition_changed_addition()
    test_delta_unsafe()

    print("")
    print("Итого проверок: %d, провалов: %d" % (checks, fails))
    if fails:
        print("FAIL")
        return 1
    print("ALL OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
