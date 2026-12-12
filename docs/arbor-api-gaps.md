# Arbor API gaps found while porting Medieval-Economy

`Server.playerId(name)` (offline name lookup, 0.4.0) also exists now; this mod has no feature that needs it yet.

1. **RESOLVED (Arbor 0.4.0): `Player.take(itemId, count)` ignores `arbor_id`.** `take` matches the
   vanilla id only, so a virtual item could not be taken safely (it could remove plain gold nuggets and leave
   the real coins: a dupe). Arbor 0.4.0 adds `takeArbor`, `countArbor` and `Player.shrinkHeld(int)`; `/deposit`
   now uses `shrinkHeld` on the held coin stack and the old reflection on `Player.handle()` is gone.
2. **No inventory view.** Proposed `Player.inventory()` returning `ItemView`s with slot and
   `arborId`, plus `ItemHandle.matches(ItemView)`. Would allow depositing from the whole inventory.
3. **No drop hook.** `PlayerDeath` cannot add drops (`PlayerDeath.killer()` exists since 0.4.0 but is not enough). Proposed `PlayerDeath.addDrop(ItemHandle, int)`
   and `Player.dropItem(ItemHandle, int)`. Needed for the death-penalty feature.
4. **No config reload.** Proposed `ModConfig.reload()` plus a reload event or `/arbor reload <mod>`.
5. **Only op levels for permissions.** Proposed permission nodes (`sender.hasPermission("medieval-economy.createcurrency")`).
