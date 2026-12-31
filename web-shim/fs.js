/*
 * Construct 3 FileSystem plugin ("scirra-file-system") emulation.
 *
 * The game uses the "<documents>" built-in picker tag (see c3runtime.js
 * expression table) with paths like:
 *   IsleOfReveries/settings.json
 *   IsleOfReveries/SystemLoad.json
 *   IsleOfReveries/MultiplayerState.json
 *   IsleOfReveries/<Slot>_Manual.json
 *   IsleOfReveries/<Slot>_Auto.json
 *
 * The native Linux extension resolves "<documents>" to the XDG Documents
 * folder. On Android we resolve it to app-private storage instead, so no
 * system picker is ever shown. Wrapper message contract (all params arrays):
 *
 *   init                 []                                   -> {pickerTags:"a\nb"}
 *   read-file            [tag, path, binary]                   -> {isOk, content}
 *   write-file           [tag, path, data, binary, append]     -> {isOk}
 *   create-folder        [tag, path]                           -> {isOk}
 *   delete-file          [tag, path, recursive]                -> {isOk}
 *   list-content         [tag, path, recursive]                -> {isOk, fileNames, folderNames}
 *   copy-file            [tag, srcPath, destPath]              -> {isOk}
 *   move-file            [tag, srcPath, destPath]              -> {isOk}
 *   show-folder-picker   [tag, mode, id, startIn]              -> {isOk, pickedFolderNames}
 *   show-open-file-picker[tag, showAcceptAll, multiple, id, startIn, accept] -> {isOk, pickedFileNames}
 *   show-save-file-picker[tag, showAcceptAll, suggestedName, id, startIn, accept] -> {isOk, pickedFileNames}
 *   shell-open / run-file                                      -> {isOk}
 *
 * fileNames/folderNames are newline-separated ("\n"), files for binary are
 * base64. list-content returns names relative to the listed folder.
 *
 * Backends (first match wins):
 *   1. window.AndroidHost with fsRead/fsWrite/fsCreateFolder/fsDelete/fsList/
 *      fsMove (and optionally fsCopy/fsClear). All methods are synchronous and
 *      return a JSON string; paths are relative to the tag root, which the
 *      Android side maps to app-private folders (e.g. "<documents>" ->
 *      filesDir/Documents). See docs/runtime-notes.md for the exact contract.
 *   2. IndexedDB (desktop browser / WebView fallback), key-value store
 *      "c3shim-fs".
 *   3. localStorage fallback.
 *
 * Test seeding: set window.__C3FS_SEED__ = {"<documents>": {"IsleOfReveries/settings.json": "..."}}
 * and optionally window.__C3FS_FRESH__ = true to wipe the fallback store first.
 */
(function () {
  "use strict";

  var W = window.C3WrapperShim;
  if (!W) { console.error("[c3-shim] fs.js requires wrapper.js to be loaded first"); return; }

  var COMPONENT_ID = "scirra-file-system";
  var ROOT = "";

  // ---------- tiny helpers ----------

  function normalizeTag(tag) {
    return String(tag === undefined || tag === null ? "" : tag).toLowerCase();
  }

  function normalizePath(p) {
    if (p === undefined || p === null) p = "";
    var raw = String(p).replace(/\\/g, "/");
    var parts = [];
    var segments = raw.split("/");
    for (var i = 0; i < segments.length; i++) {
      var seg = segments[i];
      if (!seg || seg === ".") continue;
      if (seg === "..") { parts.pop(); continue; }
      parts.push(seg);
    }
    return parts.join("/");
  }

  function joinPath(a, b) { return a ? a + "/" + b : b; }
  function parentPath(p) { var i = p.lastIndexOf("/"); return i < 0 ? "" : p.slice(0, i); }
  function baseName(p) { var i = p.lastIndexOf("/"); return i < 0 ? p : p.slice(i + 1); }

  function strToBytes(str) { return new TextEncoder().encode(str); }
  function bytesToStr(bytes) { return new TextDecoder("utf-8").decode(bytes); }
  function bytesToB64(bytes) {
    var bin = "";
    var chunk = 0x8000;
    for (var i = 0; i < bytes.length; i += chunk) {
      bin += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
    }
    return btoa(bin);
  }
  function b64ToBytes(b64) {
    var bin = atob(b64);
    var bytes = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    return bytes;
  }
  function textToB64(str) { return bytesToB64(strToBytes(str)); }
  function b64ToText(b64) { return bytesToStr(b64ToBytes(b64)); }

  function parseJsonResult(text, what) {
    if (typeof text !== "string") return { ok: false, error: what + ": AndroidHost returned non-string" };
    try { return JSON.parse(text); } catch (e) { return { ok: false, error: what + ": invalid JSON from AndroidHost: " + e }; }
  }

  // ---------- backend 1: AndroidHost (synchronous JSON bridge) ----------

  function createAndroidBackend(host) {
    function call(method, args, what) {
      try {
        var raw = host[method].apply(host, args);
        return parseJsonResult(raw, what || method);
      } catch (e) {
        console.error("[c3-shim] AndroidHost." + method + " threw", e);
        return { ok: false, error: String(e && e.message || e) };
      }
    }
    return {
      name: "AndroidHost",
      read: function (tag, path, binary) {
        var r = call("fsRead", [tag, path, !!binary], "fsRead");
        return { isOk: !!r.ok, content: r.content };
      },
      write: function (tag, path, data, binary, append) {
        var r = call("fsWrite", [tag, path, data, !!binary, !!append], "fsWrite");
        return { isOk: !!r.ok };
      },
      createFolder: function (tag, path) {
        var r = call("fsCreateFolder", [tag, path], "fsCreateFolder");
        return { isOk: !!r.ok };
      },
      remove: function (tag, path, recursive) {
        var r = call("fsDelete", [tag, path, !!recursive], "fsDelete");
        return { isOk: !!r.ok };
      },
      list: function (tag, path, recursive) {
        var r = call("fsList", [tag, path, !!recursive], "fsList");
        if (!r.ok) return { isOk: false };
        return {
          isOk: true,
          fileNames: (r.files || []).join("\n"),
          folderNames: (r.folders || []).join("\n")
        };
      },
      move: function (tag, src, dest) {
        if (typeof host.fsMove === "function") {
          return { isOk: !!call("fsMove", [tag, src, dest], "fsMove").ok };
        }
        return null; // fall back to recursive copy+delete
      },
      copy: function (tag, src, dest) {
        if (typeof host.fsCopy === "function") {
          return { isOk: !!call("fsCopy", [tag, src, dest], "fsCopy").ok };
        }
        return null;
      },
      clear: function () {
        if (typeof host.fsClear === "function") return { isOk: !!call("fsClear", [], "fsClear").ok };
        return null;
      }
    };
  }

  // ---------- backend 2/3: key-value store (IndexedDB or localStorage) ----------

  function createIdbStore() {
    var DB_NAME = "c3shim-fs";
    var STORE = "kv";
    var dbPromise = null;
    function openDb() {
      if (dbPromise) return dbPromise;
      dbPromise = new Promise(function (resolve, reject) {
        if (!window.indexedDB) { reject(new Error("IndexedDB unavailable")); return; }
        var req = indexedDB.open(DB_NAME, 1);
        req.onupgradeneeded = function () {
          var db = req.result;
          if (!db.objectStoreNames.contains(STORE)) db.createObjectStore(STORE);
        };
        req.onsuccess = function () { resolve(req.result); };
        req.onerror = function () { reject(req.error || new Error("IndexedDB open failed")); };
      });
      return dbPromise;
    }
    function tx(mode, fn) {
      return openDb().then(function (db) {
        return new Promise(function (resolve, reject) {
          var t = db.transaction(STORE, mode);
          var store = t.objectStore(STORE);
          var result;
          var request = fn(store);
          if (request) request.onsuccess = function () { result = request.result; };
          t.oncomplete = function () { resolve(result); };
          t.onerror = function () { reject(t.error || new Error("IndexedDB transaction failed")); };
          t.onabort = function () { reject(t.error || new Error("IndexedDB transaction aborted")); };
        });
      });
    }
    return {
      get: function (key) { return tx("readonly", function (s) { return s.get(key); }); },
      set: function (key, value) { return tx("readwrite", function (s) { return s.put(value, key); }); },
      del: function (key) { return tx("readwrite", function (s) { return s.delete(key); }); },
      keys: function () { return tx("readonly", function (s) { return s.getAllKeys(); }); },
      clear: function () { return tx("readwrite", function (s) { return s.clear(); }); }
    };
  }

  function createLocalStore() {
    var PREFIX = "c3shim-fs:";
    function allKeys() {
      var keys = [];
      for (var i = 0; i < localStorage.length; i++) {
        var k = localStorage.key(i);
        if (k && k.indexOf(PREFIX) === 0) keys.push(k.slice(PREFIX.length));
      }
      return keys;
    }
    return {
      get: function (key) {
        var raw = localStorage.getItem(PREFIX + key);
        if (raw === null) return null;
        try { return JSON.parse(raw); } catch (e) { return null; }
      },
      set: function (key, value) { localStorage.setItem(PREFIX + key, JSON.stringify(value)); return null; },
      del: function (key) { localStorage.removeItem(PREFIX + key); return null; },
      keys: function () { return allKeys(); },
      clear: function () {
        var keys = allKeys();
        for (var i = 0; i < keys.length; i++) localStorage.removeItem(PREFIX + keys[i]);
        return null;
      }
    };
  }

  function createKvBackend(store, name) {
    // Keys: "f|tag|path" for files (value {bin, data}), "d|tag|path" for dirs (value 1).
    // The tag root folder itself ("") always exists and is not stored.
    function fileKey(tag, path) { return "f|" + tag + "|" + path; }
    function dirKey(tag, path) { return "d|" + tag + "|" + path; }
    function allKeysOfTag(keys, tag) {
      var prefix = "f|" + tag + "|";
      var out = [];
      for (var i = 0; i < keys.length; i++) if (keys[i].indexOf(prefix) === 0) out.push(keys[i].slice(prefix.length));
      return out;
    }
    function dirsOfTag(keys, tag) {
      var prefix = "d|" + tag + "|";
      var out = [];
      for (var i = 0; i < keys.length; i++) if (keys[i].indexOf(prefix) === 0) out.push(keys[i].slice(prefix.length));
      return out;
    }
    function ensureDir(keysSet, pending, tag, path) {
      if (!path) return;
      var parts = path.split("/");
      var cur = "";
      for (var i = 0; i < parts.length; i++) {
        cur = cur ? cur + "/" + parts[i] : parts[i];
        if (!keysSet.has(dirKey(tag, cur))) pending.push(store.set(dirKey(tag, cur), 1));
      }
    }
    function decodeForRead(entry, binary) {
      if (binary) {
        if (entry.bin) return entry.data;
        return textToB64(entry.data);
      }
      if (entry.bin) return b64ToText(entry.data);
      return entry.data;
    }
    function combine(existing, data, binary, append) {
      if (!append || !existing) return { bin: !!binary, data: data };
      if (existing.bin && binary) return { bin: true, data: bytesToB64(concatBytes(b64ToBytes(existing.data), b64ToBytes(data))) };
      if (existing.bin && !binary) return { bin: true, data: bytesToB64(concatBytes(b64ToBytes(existing.data), strToBytes(data))) };
      if (!existing.bin && binary) return { bin: true, data: bytesToB64(concatBytes(strToBytes(existing.data), b64ToBytes(data))) };
      return { bin: false, data: existing.data + data };
    }
    function concatBytes(a, b) {
      var out = new Uint8Array(a.length + b.length);
      out.set(a, 0); out.set(b, a.length);
      return out;
    }

    return {
      name: name,
      read: async function (tag, path, binary) {
        var entry = await store.get(fileKey(tag, path));
        if (!entry) return { isOk: false };
        return { isOk: true, content: decodeForRead(entry, binary) };
      },
      write: async function (tag, path, data, binary, append) {
        var existing = append ? await store.get(fileKey(tag, path)) : null;
        var value = combine(existing, data, binary, append);
        var keys = await store.keys();
        var keySet = new Set(keys);
        var pending = [];
        ensureDir(keySet, pending, tag, parentPath(path));
        pending.push(store.set(fileKey(tag, path), value));
        await Promise.all(pending);
        return { isOk: true };
      },
      createFolder: async function (tag, path) {
        var keys = await store.keys();
        var keySet = new Set(keys);
        var pending = [];
        ensureDir(keySet, pending, tag, path);
        await Promise.all(pending);
        return { isOk: true };
      },
      remove: async function (tag, path, recursive) {
        var keys = await store.keys();
        var fk = fileKey(tag, path), dk = dirKey(tag, path);
        if (keys.indexOf(fk) >= 0) { await store.del(fk); return { isOk: true }; }
        if (keys.indexOf(dk) < 0) return { isOk: false };
        var prefixF = fk + "/";
        var prefixD = dk + "/";
        var children = keys.filter(function (k) {
          return k.indexOf(prefixF) === 0 || k.indexOf(prefixD) === 0;
        });
        if (children.length && !recursive) return { isOk: false };
        var pending = children.map(function (k) { return store.del(k); });
        pending.push(store.del(dk));
        await Promise.all(pending);
        return { isOk: true };
      },
      list: async function (tag, path, recursive) {
        var keys = await store.keys();
        var tagFiles = allKeysOfTag(keys, tag);
        var tagDirs = dirsOfTag(keys, tag);
        var prefix = path ? path + "/" : "";
        var folderExists = !path || tagDirs.indexOf(path) >= 0 || tagFiles.some(function (p) { return p.indexOf(prefix) === 0; });
        if (!folderExists) return { isOk: false };
        var files = [];
        var folders = new Set();
        for (var i = 0; i < tagFiles.length; i++) {
          var p = tagFiles[i];
          if (prefix && p.indexOf(prefix) !== 0) continue;
          var rel = p.slice(prefix.length);
          var slash = rel.indexOf("/");
          if (slash < 0) files.push(rel);
          else {
            folders.add(rel.slice(0, slash));
            if (recursive) files.push(rel);
          }
        }
        for (var j = 0; j < tagDirs.length; j++) {
          var d = tagDirs[j];
          if (prefix && d.indexOf(prefix) !== 0) continue;
          var relD = d.slice(prefix.length);
          if (!relD) continue;
          var slashD = relD.indexOf("/");
          if (slashD < 0) folders.add(relD);
          else if (recursive) folders.add(relD);
        }
        files.sort();
        var folderArr = Array.from(folders).sort();
        return { isOk: true, fileNames: files.join("\n"), folderNames: folderArr.join("\n") };
      },
      // copy/move return null so the generic helper handles them with read/write/list.
      move: function () { return null; },
      copy: function () { return null; },
      clear: async function () { await store.clear(); return { isOk: true }; }
    };
  }

  // ---------- backend selection ----------

  var backend;
  (function selectBackend() {
    var host = window.AndroidHost;
    if (host && typeof host.fsRead === "function" && typeof host.fsWrite === "function" &&
        typeof host.fsList === "function" && typeof host.fsDelete === "function" &&
        typeof host.fsCreateFolder === "function") {
      backend = createAndroidBackend(host);
      return;
    }
    if (window.indexedDB) {
      backend = createKvBackend(createIdbStore(), "IndexedDB");
    } else if (window.localStorage) {
      backend = createKvBackend(createLocalStore(), "localStorage");
    } else {
      // last resort: in-memory store with the same interface as localStorage
      var mem = new Map();
      backend = createKvBackend({
        get: function (k) { return mem.has(k) ? mem.get(k) : null; },
        set: function (k, v) { mem.set(k, v); return null; },
        del: function (k) { mem.delete(k); return null; },
        keys: function () { return Array.from(mem.keys()); },
        clear: function () { mem.clear(); return null; }
      }, "memory");
    }
  })();

  // ---------- generic copy / move on top of read/write/list/remove ----------

  async function copyFileRecursive(tag, src, dest) {
    var srcRead = await backend.read(tag, src, true);
    if (!srcRead.isOk) return false;
    var srcList = await backend.list(tag, src, true);
    if (!srcList.isOk) {
      var w = await backend.write(tag, dest, srcRead.content, true, false);
      return !!w.isOk;
    }
    // It's a folder.
    var files = srcList.fileNames ? srcList.fileNames.split("\n") : [];
    var folders = srcList.folderNames ? srcList.folderNames.split("\n") : [];
    var i;
    var rootCreate = await backend.createFolder(tag, dest);
    if (!rootCreate.isOk) return false;
    for (i = 0; i < folders.length; i++) {
      var fc = await backend.createFolder(tag, joinPath(dest, folders[i]));
      if (!fc.isOk) return false;
    }
    for (i = 0; i < files.length; i++) {
      var s = joinPath(src, files[i]);
      var d = joinPath(dest, files[i]);
      var r = await backend.read(tag, s, true);
      if (!r.isOk) return false;
      var wr = await backend.write(tag, d, r.content, true, false);
      if (!wr.isOk) return false;
    }
    return true;
  }

  async function copyOrMove(tag, src, dest, isMove) {
    var direct = isMove && backend.move ? backend.move(tag, src, dest) : (!isMove && backend.copy ? backend.copy(tag, src, dest) : null);
    if (direct !== null && direct !== undefined) return direct;
    var ok = await copyFileRecursive(tag, src, dest);
    if (!ok) return { isOk: false };
    if (isMove) {
      var del = await backend.remove(tag, src, true);
      if (!del.isOk) return { isOk: false };
    }
    return { isOk: true };
  }

  // ---------- message handler ----------

  function wrapResult(res) {
    // Ensure every reply has boolean isOk at minimum.
    if (!res || typeof res !== "object") return { isOk: false };
    return res;
  }

  async function handle(messageId, params) {
    var tag = normalizeTag(params[0]);
    switch (messageId) {
      case "init": {
        var extra = typeof window.__C3FS_PICKER_TAGS__ === "string" ? window.__C3FS_PICKER_TAGS__ : "";
        return { pickerTags: extra };
      }
      case "read-file": {
        var path = normalizePath(params[1]);
        var binary = !!params[2];
        var r = await backend.read(tag, path, binary);
        if (!r.isOk) return { isOk: false };
        return { isOk: true, content: r.content };
      }
      case "write-file": {
        var wpath = normalizePath(params[1]);
        var data = params[2];
        var wbin = !!params[3];
        var append = !!params[4];
        if (typeof data !== "string") data = String(data);
        return wrapResult(await backend.write(tag, wpath, data, wbin, append));
      }
      case "create-folder":
        return wrapResult(await backend.createFolder(tag, normalizePath(params[1])));
      case "delete-file":
        return wrapResult(await backend.remove(tag, normalizePath(params[1]), !!params[2]));
      case "list-content": {
        var l = await backend.list(tag, normalizePath(params[1]), !!params[2]);
        if (!l.isOk) return { isOk: false };
        return { isOk: true, fileNames: l.fileNames, folderNames: l.folderNames };
      }
      case "copy-file":
        return wrapResult(await copyOrMove(tag, normalizePath(params[1]), normalizePath(params[2]), false));
      case "move-file":
        return wrapResult(await copyOrMove(tag, normalizePath(params[1]), normalizePath(params[2]), true));
      case "show-folder-picker":
      case "show-open-file-picker":
      case "show-save-file-picker": {
        // No native folder dialog on Android: the game only uses the
        // built-in "<documents>" tag, so "picking" is just the private root.
        // The launcher UI handles import/export separately.
        if (messageId === "show-save-file-picker") {
          var suggested = params[2] || "";
          return { isOk: true, pickedFileNames: suggested };
        }
        if (messageId === "show-open-file-picker") return { isOk: true, pickedFileNames: "" };
        return { isOk: true, pickedFolderNames: "" };
      }
      case "shell-open": {
        if (window.AndroidHost && typeof window.AndroidHost.shellOpen === "function") {
          try { window.AndroidHost.shellOpen(tag, normalizePath(params[1])); } catch (e) { /* ignore */ }
          return { isOk: true };
        }
        return { isOk: true };
      }
      case "run-file": {
        if (window.AndroidHost && typeof window.AndroidHost.runFile === "function") {
          try { window.AndroidHost.runFile(tag, normalizePath(params[1])); return { isOk: true }; } catch (e) { /* ignore */ }
        }
        return { isOk: false };
      }
      default:
        console.warn("[c3-shim] unhandled FileSystem message:", messageId, previewParams(params));
        return { isOk: false, error: "unsupported message " + messageId };
    }
  }

  function previewParams(params) {
    try {
      return params.map(function (p) { return typeof p === "string" && p.length > 120 ? p.slice(0, 120) + "…" : p; });
    } catch (e) { return params; }
  }

  // ---------- seeding (tests + Android preload) ----------

  async function applySeed() {
    if (backend.clear && (window.__C3FS_FRESH__ === true || window.__C3FS_SEED_CLEAR__ === true)) {
      try { await backend.clear(); } catch (e) { console.warn("[c3-shim] failed to clear FS", e); }
    }
    var seed = window.__C3FS_SEED__;
    if (seed && typeof seed === "object") {
      var tags = Object.keys(seed);
      for (var i = 0; i < tags.length; i++) {
        var tag = normalizeTag(tags[i]);
        var files = seed[tags[i]] || {};
        var paths = Object.keys(files);
        for (var j = 0; j < paths.length; j++) {
          var value = files[paths[j]];
          var binary = false;
          var content = value;
          if (value && typeof value === "object") { binary = !!value.binary; content = value.content; }
          await backend.write(tag, normalizePath(paths[j]), content, binary, false);
        }
      }
    }
    window.__C3FS_SEED_APPLIED__ = true;
  }
  var ready = applySeed().catch(function (e) { console.error("[c3-shim] seeding failed", e); });

  W.registerComponent(COMPONENT_ID, function (messageId, params) {
    return ready.then(function () { return handle(messageId, params); }).then(function (res) {
      res = wrapResult(res);
      return res;
    }, function (err) {
      console.error("[c3-shim] FileSystem handler failed", messageId, err);
      return { isOk: false, error: String(err && err.message || err) };
    });
  });

  // ---------- debug / test helpers ----------

  window.C3ShimFS = {
    get backend() { return backend.name; },
    ready: ready,
    read: function (tag, path) { return ready.then(function () { return backend.read(normalizeTag(tag), normalizePath(path), false); }); },
    write: function (tag, path, data, binary, append) {
      return ready.then(function () { return backend.write(normalizeTag(tag), normalizePath(path), data, !!binary, !!append); });
    },
    list: function (tag, path, recursive) { return ready.then(function () { return backend.list(normalizeTag(tag), normalizePath(path), !!recursive); }); },
    remove: function (tag, path, recursive) { return ready.then(function () { return backend.remove(normalizeTag(tag), normalizePath(path), !!recursive); }); },
    rawList: function (tag) {
      return ready.then(function () { return backend.list(normalizeTag(tag), "", true); });
    }
  };
})();
