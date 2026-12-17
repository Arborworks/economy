# Changelog

## Unreleased

## 0.4.0 (2026-12-17)

- Crash safety (Arbor 0.9.0 or later): every purse change (`/deposit`, `/withdraw`, the bank screen, the Coin Vault, `/pay`) also stores a receipt in the player's own save (Arbor `PlayerSave`), and the player's file is written right after it, so a server kill between the purse file and the player's inventory save no longer duplicates (deposit) or loses (withdraw) coins; restoring an older world, a double crash, an upgrade from 0.3.0 purse files and a downgrade keep purse and coins together. A payment is not sent back by a lost save. On an older Arbor the behaviour is as in 0.3.0. New option `flush-player-save`.
- New service `dev.danielstephenson.arbor.economy.api.EconomyApi` for other mods (`depends=economy`): `balance(Player)`, `buy(Player, price, giveItems)`, `sell(Player, price, takeItems)` and `transfer(Player, UUID, amount)`. The item move is a callback that runs together with the coin change, with the same crash safety as the commands; false or a throw puts the purse back. Refusals (insufficient, over the cap, unreadable purse, invalid amount, no purse, callback refused) change nothing.

## 0.3.0 (2026-12-15)

- Known limit: a server crash between a purse write and the next world save can duplicate or lose the coins of a `/deposit` or
  `/withdraw` made just before it.
- New `/pay <player> <amount>` with confirmations for payer and payee (chat, plus the action bar for the payee) and clear refusals.
- New `/bank` screen (Arbor 0.7.0 server screens): balance, deposit, withdraw 1/10/64 and pay by name; a clickable chat fallback for clients without Arbor.
- The balance shows in a per-player sidebar line (`balance-sidebar`, default on), updated after every change.
- Amounts are formatted consistently (`1 coin`, `1,234 coins`); `/withdraw` and `/pay` print usage without arguments; clearer error texts; `/econ help` lists the new commands.
- New **Coin Vault** block (an Arbor virtual block, a gold block with an identity record): right-click with coins in your main hand to deposit them, with anything else to open the bank. Craftable (a gold block and a chest, shapeless: it costs at least its stand-in) and `/econ vault` for operators; breaking it drops the vault item (`vault-drop-in-creative`). Without the mod it is a plain gold block.
- Requires Arbor 0.8.0 (the vault needs virtual blocks). The purse data format is unchanged.

## 0.2.0 (2026-12-11)

- Renamed from `medieval-economy` to `economy` (mod id, jar, package, `economy:coin`, `config/economy.properties`, `arbor-data/economy/`); no data migration because it had no users.
