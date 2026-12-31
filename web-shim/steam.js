/*
 * Minimal Construct 3 Steamworks_Ext ("scirra-steam") wrapper stub.
 *
 * The plugin's constructor only registers wrapper handlers and (if the wrapper
 * component is present) starts #init(): it sends "init" and reads
 * result["isAvailable"]. With isAvailable=false it never touches Steam again,
 * except for a one-way "run-callbacks" message every tick and, while loading,
 * a one-way "d3d11-overlay"/"tick" message. Both are ignored here.
 *
 * The game's event code never references the Steamworks object, so a stub is
 * sufficient. Steam is NOT required to play.
 */
(function () {
  "use strict";
  var W = window.C3WrapperShim;
  if (!W) { console.error("[c3-shim] steam.js requires wrapper.js to be loaded first"); return; }

  var STEAM_RESULT = {
    isAvailable: false,
    isRunningOnSteamDeck: false,
    personaName: "",
    accountId: 0,
    steamId64Bit: "",
    staticAccountKey: "",
    appOwnerAccountId: 0,
    appOwnerSteamId64Bit: "",
    appOwnerStaticAccountKey: "",
    playerSteamLevel: 0,
    appId: 0,
    steamUILanguage: "",
    currentGameLanguage: "",
    availableGameLanguages: ""
  };

  W.registerComponent("scirra-steam", function (messageId, params) {
    switch (messageId) {
      case "init":
        return STEAM_RESULT;
      case "run-callbacks":
        return {};
      case "find-leaderboard":
        return { isOk: false };
      case "write-leaderboard-score":
      case "read-leaderboard-entries":
        return { isOk: false };
      default:
        // One-way messages (run-callbacks, d3d11-overlay, etc.) never reach
        // here with a response; anything else is simply unavailable.
        return { isOk: false };
    }
  });

  window.C3ShimSteam = { isAvailable: false };
})();
