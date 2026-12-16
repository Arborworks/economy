# Changelog

## Unreleased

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
