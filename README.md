# Medieval Economy (Arbor mod)

A port of the Spigot plugin [Medieval-Economy](https://github.com/Dans-Plugins/Medieval-Economy)
to [Arbor](https://github.com/Arborworks) on Minecraft 26.3. Every player has a virtual
coinpurse, and coins can also be held as a physical item.

The coin is a **virtual item**: a vanilla gold nugget with a custom name, lore and an
`arbor_id` of `medieval-economy:coin`. No game files are changed.

## Commands

| Command | What it does |
| --- | --- |
| `/balance` | Show the coins in your coinpurse. |
| `/deposit [amount]` | Move coins you hold in your main hand into the purse. Without an amount, the whole held stack. Only real coins count. |
| `/withdraw <amount>` | Move coins from the purse into your inventory (what does not fit drops at your feet). At most `max-withdraw` at a time. |
| `/econ [help]` | List the commands. |
| `/econ createcurrency [n]` | Operators (level 2): conjure `n` coins (default 1). |

A new player gets a purse with `starter-coins` coins, some bread and a writable book.

## Config

`config/medieval-economy.properties`, written with defaults on first load and read at startup
(restart to apply changes):

| Key | Default |
| --- | --- |
| `coin-stand-in` | `minecraft:gold_nugget` (the vanilla item the coin is built on) |
| `coin-name` | `Gold Coin` |
| `coin-model` | `minecraft:gold_nugget` (`item_model`; point at a resource-pack model if you have one) |
| `coin-lore-1..3` | three lore lines |
| `max-withdraw` | `2304` |
| `starter-coins` | `50` |
| `starter-bread` | `10` |
| `starter-book` | `true` |

## Data and safety

Each purse is `arbor-data/medieval-economy/players/<uuid>.properties` (`coins=<n>`), written by
Arbor's `DataStore` as temp file plus atomic rename. A record that cannot be parsed, or is
negative, is never overwritten: the command fails and the file is left for you to look at.
Deposits credit the purse first and then take the coins, and revert the credit if taking fails.
Withdrawals debit first and refund if the give fails. A failure can lose nothing silently, and a
crash between the two steps can at worst leave the player with the coins in both places for a
moment (it cannot destroy coins).

## If you remove the mod

Delete `mods/medieval-economy.jar`. The world loads on the plain game; coins in inventories stay
as named gold nuggets (the `arbor_id` is inert custom data). Purse balances stay in
`arbor-data/` untouched, and come back if you reinstall. `check.sh` proves this on a real server.

## Build and test

```
JAVA_HOME=<jdk 25> ARBOR_REPO=<arbor checkout> ./check.sh
```

Builds the jar against Arbor, then starts a real 26.3 server in a scratch directory (port from
`ARBOR_PORT`, default 25620; `ARBOR_TEST_REQUIRES=<version>` lets a pre-0.4.0 checkout load the mod for the run; `/deposit` also refuses a plain gold nugget) and drives the commands with the scripted bot: first join, deposit,
withdraw, refusals, restart persistence, op-only command, then a run with the mod removed.

## Not ported (yet)

Death penalty drop, `/econ reload`, configurable message texts, fine-grained permission nodes,
bStats/trace reporting, Spigot data import, depositing from the whole inventory.
See [docs/arbor-api-gaps.md](docs/arbor-api-gaps.md) for the Arbor changes that would unlock them (the `takeArbor`/`shrinkHeld` gap is resolved in Arbor 0.4.0; this mod now requires it).

## Licence

MIT.
