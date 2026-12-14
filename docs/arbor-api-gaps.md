# Arbor API gaps found while porting Medieval-Economy

`Server.playerId(name)` (offline name lookup, 0.4.0) also exists now; this mod has no feature that needs it yet.

1. **RESOLVED (Arbor 0.4.0): `Player.take(itemId, count)` ignores `arbor_id`.** `take` matches the
   vanilla id only, so a virtual item could not be taken safely (it could remove plain gold nuggets and leave
   the real coins: a dupe). Arbor 0.4.0 adds `takeArbor`, `countArbor` and `Player.shrinkHeld(int)`; `/deposit`
   now uses `shrinkHeld` on the held coin stack and the old reflection on `Player.handle()` is gone.
2. **RESOLVED on Arbor main (after 0.7.0): `Player.inventory()`.** It was missing; the proposal was `Player.inventory()` returning item views with slot and
   `arborId`. The mod does not use it yet; it would allow depositing from the whole inventory.
3. **RESOLVED on Arbor main (after 0.7.0): `PlayerDeath.addDrop`.** Was: no drop hook. `PlayerDeath` cannot add drops (`PlayerDeath.killer()` exists since 0.4.0 but is not enough). The death-penalty feature can use it once a release carries it.
4. **RESOLVED on Arbor main (after 0.7.0): `ModConfig.reload()` and `onReload`.** Was: no config reload.
5. **RESOLVED on Arbor main (after 0.7.0): permission nodes.** `CommandBuilder.permission(...)` and `PermissionProvider` replace the op-level-only check. Not used by the mod yet.
