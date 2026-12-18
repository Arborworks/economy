# Economy (Arbor mod)

A port of the Spigot plugin [Medieval-Economy](https://github.com/Dans-Plugins/Medieval-Economy)
to [Arbor](https://github.com/Arborworks) on Minecraft 26.3. Every player has a virtual
coinpurse, and coins can also be held as a physical item.

The coin is a **virtual item**: a vanilla gold nugget with a custom name, lore and an
`arbor_id` of `economy:coin`. No game files are changed.

![A new player with the starter kit in the hotbar (50 Gold Coins, bread, a writable book) and /balance answering "You have 0 coins in your coinpurse"](docs/media/balance-and-starter-kit.png)

*A new player's first moments: the starter kit in the hotbar, and an empty coinpurse.*

## Commands

The coin is a real item with a name and lore. Hovering it in the inventory shows them:

![The Gold Coin tooltip in the inventory: name, "The currency of the Continent." and the list of commands](docs/media/coin-tooltip.png)

| Command | What it does |
| --- | --- |
| `/balance` | Show the coins in your coinpurse. |
| `/deposit [amount]` | Move coins you hold in your main hand into the purse. Without an amount, the whole held stack. Only real coins count. |
| `/withdraw <amount>` | Move coins from the purse into your inventory (what does not fit drops at your feet). At most `max-withdraw` at a time. |
| `/pay <player> <amount>` | Give coins from your purse to another player (a tab-completed online player). Both of you get a confirmation; the payee also sees it above the hotbar. Refuses self-payment, a non-positive amount and not enough coins, each with the reason. |
| `/bank` | Opens the coinpurse screen (Arbor 0.7.0 clients): your balance, buttons to deposit what you hold and withdraw 1, 10 or 64, and a name and amount to pay. The result shows on the screen. Without Arbor on the client it prints the balance and clickable `[Deposit held coins] [Withdraw 10] [Pay...]` in chat instead. |
| `/econ [help]` | List the commands. |
| `/econ createcurrency [n]` | Operators (level 2): conjure `n` coins (default 1, at most `max-withdraw` at a time). |
| `/econ vault` | Operators (level 2): get a Coin Vault item (it is also craftable, see [The Coin Vault](#the-coin-vault-a-virtual-block)). |

Your balance is always visible: a sidebar line ("Coinpurse: 1,234 coins", only you see it) that updates after every change; set `balance-sidebar=false` if another mod needs the sidebar. Amounts print as `1 coin`, `1,234 coins` everywhere. `/withdraw` and `/pay` without arguments print their usage.

A new player gets `starter-coins` coins as items (the purse itself starts empty), some bread and a writable book.

`/deposit` moves the coins in your hand into the purse:

![/deposit with 50 coins in hand: "Deposited 50 coins. You now have 50 in your coinpurse."](docs/media/deposit.png)

`/withdraw <amount>` turns purse coins back into items:

![/withdraw 10: "Withdrew 10 coins. 40 left in your coinpurse.", with 10 coins now in the hotbar](docs/media/withdraw.png)

`/econ help` lists the commands:

![The /econ help reply listing /balance, /deposit, /withdraw and /econ createcurrency](docs/media/econ-help.png)

`/econ createcurrency [n]` (operators only) conjures coins straight into the inventory:

![/econ createcurrency 5 as an operator: "5 currency created." and the coin stack in the hotbar grown by 5](docs/media/econ-createcurrency.png)

### The `/bank` screen

`/bank` opens the coinpurse screen. A new player's purse is empty, and the screen says how to fill it:

![The Coinpurse screen with Balance: 0 coins, the hint "Hold coins in your main hand to deposit them.", the buttons Deposit held, Withdraw 1, Withdraw 10 and Withdraw 64, the Pay a player fields and Close](docs/media/bank-screen.png)

**Deposit held** moves the coins in the main hand into the purse, and the result shows on the screen:

![The Coinpurse screen after Deposit held: Balance: 50 coins and "Deposited 50 coins. You now have 50 coins in your coinpurse."](docs/media/bank-deposit.png)

**Withdraw 10** takes coins out as items:

![The Coinpurse screen after Withdraw 10: Balance: 40 coins and "Withdrew 10 coins. 40 coins left in your coinpurse."](docs/media/bank-withdraw.png)

To pay another player, type their name and an amount:

![The Pay a player fields filled in with the name AliceBot and the amount 5](docs/media/bank-pay-form.png)

and press **Pay**; the screen reports the payment and the new balance:

![The Coinpurse screen after paying: Balance: 35 coins and "You paid 5 coins to AliceBot. You have 35 coins left."](docs/media/bank-pay-sent.png)

Closing the screen leaves the balance sidebar visible on the right (only the player sees it, and it updates after each change):

![The game view with the sidebar "Coinpurse 35 coins" on the right and the coins and bread in the hotbar](docs/media/balance-sidebar.png)

`/pay <player> <amount>` does the same from the chat:

![/pay AliceBot 3 answered with "You paid 3 coins to AliceBot. You have 32 coins left." and the sidebar showing 32 coins](docs/media/pay-chat.png)

## The Coin Vault (a virtual block)

A gold-block-looking **Coin Vault** (craft it: a gold block and a chest, shapeless, or `/econ vault` as an operator). Place it anywhere; **right-click with coins in your main hand** to deposit them into your coinpurse, **right-click with anything else** to open the bank screen. Sneak-click builds against it. Breaking it drops the Coin Vault item.

It is an Arbor *virtual block*: the world holds an ordinary gold block, and Arbor keeps the identity record in `arbor-data/economy/blocks/` beside the world. If the block is changed by a piston, explosion or `/setblock`, the record is dropped and the vault is simply gone; if this mod is removed, the vaults are plain gold blocks and the world loads without a warning about them. A plain gold block is never a vault. Needs Arbor 0.8.0 or later.

![A Coin Vault (a gold block) placed in front of the player](docs/media/vault-placed.png)

![Right-clicking the vault opens the bank screen](docs/media/vault-bank.png)

*Taken with the real 26.3 client, headless (`scripts/client-steps-vault.sh`).* `scripts/run-economy-test.sh` (section 2c) proves placing, depositing, the bank, breaking and the mod removal on a real server.

## Config

`config/economy.properties`, written with defaults on first load and read at startup
(restart to apply changes):

| Key | Default |
| --- | --- |
| `coin-stand-in` | `minecraft:gold_nugget` (the vanilla item the coin is built on) |
| `coin-name` | `Gold Coin` |
| `coin-model` | `minecraft:gold_nugget` (`item_model`; point at a resource-pack model if you have one) |
| `coin-lore-1` | `The currency of the Continent.` |
| `coin-lore-2` | `Best kept in a coinpurse.` |
| `coin-lore-3` | `useful commands: /balance /deposit /withdraw /pay /bank` |
| `max-withdraw` | `2304` |
| `balance-sidebar` | `true` (show each player's balance in their own sidebar) |
| `flush-player-save` | `true` (write the player's file right after a purse change; the receipt keeps the purse right without it) |
| `starter-coins` | `50` |
| `starter-bread` | `10` |
| `starter-book` | `true` |
| `vault-drop-in-creative` | `false` (whether breaking a Coin Vault in creative mode drops the vault item) |

## For other mods

Economy offers `EconomyApi` (`context.services().lookup(EconomyApi.class)`): `balance(Player)`, `buy(Player, price, giveItems)`,
`sell(Player, price, takeItems)` and `transfer(Player, UUID, amount)`. The item move is a callback run together with the coin change (a
trade changes coins and items, and only the economy can make both reach disk together); false or a throw puts the purse back. A mod using
it lists `depends=economy` and compiles against `economy.jar`. It never creates a purse, never touches an unreadable record, and a
refused call changes nothing. Server thread only.

## Data and safety

Each purse is `arbor-data/economy/players/<uuid>.properties` (`coins=<n>`, plus `seq`, `stamp` and `adopt` written by the
crash-safety ledger; the released versions ignore those keys), written by Arbor's `DataStore` as temp file plus atomic
rename. A record that cannot be parsed, or is negative, is never overwritten: the command fails and the file is left
for you to look at. Deposits (the command, the bank screen and the Coin Vault) and withdrawals change the purse, a
receipt and the player's items in one call; `/pay` debits the payer first, then credits the payee, and undoes the
debit if the credit fails; a payee whose record is unreadable or missing is refused and left alone.

**Crash safety (needs Arbor 0.9.0 or later; older Arbor behaves as 0.3.0 did).** The purse file is written at once,
but the game saves a player's items only at its next player save, so a crash in between used to duplicate coins
after a deposit and lose them after a withdraw. Now every change also stores a receipt (`<number>.<balance>`) in
the player's own save (a scoreboard tag `arbor:economy:purse:<n>.<balance>`, written together with the inventory),
and the player's file is written right after the change (`flush-player-save`). On join and before each command
the purse is compared with the receipt and the player's file decides: a purse that is ahead of the saved player goes
back, one that is behind goes forward, so restoring an older world brings the purse back with the items. A
missing receipt (the game does not copy tags to a respawned player) never means "revert": it is written again from
the purse. A payment is not tied to the payer's items, so a lost player save never sends it back. Removing Arbor
or the mod leaves the tag as an ordinary tag (`/tag <player> list`).
Not covered: coins on the ground or in chests; with `flush-player-save=false` a change made before the player's first
save after an upgrade, and a deposit followed by a payment before any save; a kill between the two writes of a
`/pay` loses the payment for the payer (never a duplicate); a mod or player that edits purse files by hand while
the player's save is lost is applied on top of the saved balance.

## If you remove the mod

Delete `mods/economy.jar`. The world loads on the plain game; coins in inventories stay
as named gold nuggets (the `arbor_id` is inert custom data). Purse balances stay in
`arbor-data/` untouched, and come back if you reinstall. `check.sh` proves this on a real server.

## Build and test

```
JAVA_HOME=<jdk 25> ARBOR_REPO=<arbor checkout> ./check.sh
```

Builds the jar against Arbor, then starts a real 26.3 server in a scratch directory (port from
`ARBOR_PORT`, default 25620; `ARBOR_TEST_REQUIRES=<version>` lets a pre-0.4.0 checkout load the mod for the run; `/deposit` also refuses a plain gold nugget) and drives the commands with the scripted bot: first join, deposit,
withdraw, pay between two bots, the bank chat fallback, the sidebar line, refusals, restart persistence, op-only command, then a run with the mod removed.
`ARBOR_REPO` defaults to `../arbor`, else `../mc-arbor`; `ARBOR_SKIP_SERVER=1` stops after the build. The unit checks alone
run with `JAVA_HOME=<jdk 25> [ARBOR_REPO=<arbor checkout>] scripts/unit-test.sh`.

## Not ported (yet)

Death penalty drop, `/econ reload`, configurable message texts, fine-grained permission nodes,
bStats/trace reporting, Spigot data import, depositing from the whole inventory.
See [docs/arbor-api-gaps.md](docs/arbor-api-gaps.md) for the Arbor changes that would unlock them (the `takeArbor`/`shrinkHeld` gap is resolved in Arbor 0.4.0; this mod now requires it).

## Licence

MIT.
