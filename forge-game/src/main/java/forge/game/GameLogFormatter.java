package forge.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map.Entry;

import com.google.common.collect.Iterables;
import com.google.common.collect.Multimap;
import com.google.common.eventbus.Subscribe;

import forge.game.GameLogFact.Kind;
import forge.game.card.CardView;
import forge.game.card.CounterEnumType;
import forge.game.event.*;
import forge.game.event.GameEventCardDamaged.DamageType;
import forge.game.player.PlayerView;
import forge.game.spellability.StackItemView;
import forge.game.zone.ZoneType;
import forge.util.*;

public class GameLogFormatter extends IGameEventVisitor.Base<GameLogEntry> {
    private final Localizer localizer = Localizer.getInstance();
    private final GameLog log;
    public GameLogFormatter(GameLog gameLog) {
        log = gameLog;
    }

    private String formatDuration(long millis) {
        long totalSeconds = millis / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return hours > 0
                ? String.format("%dh : %02dm : %02ds", hours, minutes, seconds)
                : String.format("%dm : %02ds", minutes, seconds);
    }

    @Override
    public GameLogEntry visit(GameEventGameOutcome ev) {
        // Match Duration
        if (log.getMatchStartMillis() >= 0) { // defend against it somehow still never being set
            long durationMillis = System.currentTimeMillis() - log.getMatchStartMillis();
            log.add(new GameLogEntry(GameLogEntryType.GAME_OUTCOME, localizer.getMessage("lblMatchDuration") + " " + formatDuration(durationMillis),
                    null, GameLogFact.of(Kind.DURATION, null, null, (int) (durationMillis / 1000), 0))); //custom
        }

        // Turn number counted from the starting player
        int lastTurn = (int)Math.ceil((float)ev.lastTurnNumber() / 2.0);
        log.add(new GameLogEntry(GameLogEntryType.GAME_OUTCOME, localizer.getMessage("lblTurn") + " " + lastTurn,
                null, GameLogFact.of(Kind.LAST_TURN, null, null, ev.lastTurnNumber(), 0))); //custom

        for (String outcome : ev.outcomeStrings()) {
            log.add(new GameLogEntry(GameLogEntryType.GAME_OUTCOME, outcome, null, GameLogFact.of(Kind.OUTCOME, null, null))); //custom
        }
        return new GameLogEntry(GameLogEntryType.MATCH_RESULTS, ev.matchSummary());
    }

    @Override
    public GameLogEntry visit(GameEventScry ev) {
        String scryOutcome;
        if (ev.toTop() > 0 && ev.toBottom() > 0) {
            scryOutcome = localizer.getMessage("lblLogScryTopBottomLibrary").replace("%s", ev.player().toString()).replace("%top", String.valueOf(ev.toTop())).replace("%bottom", String.valueOf(ev.toBottom()));
        } else if (ev.toBottom() == 0) {
            scryOutcome = localizer.getMessage("lblLogScryTopLibrary").replace("%s", ev.player().toString()).replace("%top", String.valueOf(ev.toTop()));
        } else {
            scryOutcome = localizer.getMessage("lblLogScryBottomLibrary").replace("%s", ev.player().toString()).replace("%bottom", String.valueOf(ev.toBottom()));
        }

        return new GameLogEntry(GameLogEntryType.STACK_RESOLVE, scryOutcome);
    }

    @Override
    public GameLogEntry visit(GameEventSurveil ev) {
        String surveilOutcome;
        if (ev.toLibrary() > 0 && ev.toGraveyard() > 0) {
            surveilOutcome = localizer.getMessage("lblLogSurveiledToLibraryGraveyard", ev.player(), ev.toLibrary(), ev.toGraveyard());
        } else if (ev.toGraveyard() == 0) {
            surveilOutcome = localizer.getMessage("lblLogSurveiledToLibrary", ev.player(), ev.toLibrary());
        } else {
            surveilOutcome = localizer.getMessage("lblLogSurveiledToGraveyard", ev.player(), ev.toGraveyard());
        }

        return new GameLogEntry(GameLogEntryType.STACK_RESOLVE, surveilOutcome);
    }

    @Override
    public GameLogEntry visit(GameEventSpellResolved ev) {
        String messageForLog = ev.hasFizzled() ? localizer.getMessage("lblLogCardAbilityFizzles", ev.spell().getHostCard().getName()) : ev.stackDescription();
        return new GameLogEntry(GameLogEntryType.STACK_RESOLVE, messageForLog, ev.spell().getHostCard(),
                GameLogFact.of(Kind.RESOLVE, null, ev.spell().getHostCard(), 0, ev.hasFizzled() ? 1 : 0)); //custom
    }

    @Override
    public GameLogEntry visit(GameEventSpellAbilityCast event) {
        String player = event.si().getActivatingPlayer().getName();
        String action = event.sa().isSpell() ? localizer.getMessage("lblCast")
                : event.si().isTrigger() ? localizer.getMessage("lblTriggered")
                        : localizer.getMessage("lblActivated");
        String siText = event.si() != null ? event.si().getText() : "";
        String object = siText != null && siText.startsWith("Morph ")
                ? localizer.getMessage("lblMorph")
                : event.sa().getHostCard().getName();

        String messageForLog;

        if (event.targetDescription() != null) {
            messageForLog = localizer.getMessage("lblLogPlayerActionObjectWitchTarget", player, action, object, event.targetDescription());
        } else {
            messageForLog = localizer.getMessage("lblLogPlayerActionObject", player, action, object);
        }

        //custom: the structured form keeps the target objects, which the message only has as text
        final List<GameEntityView> targets = new ArrayList<>();
        if (event.si().getTargetPlayers() != null) {
            targets.addAll(event.si().getTargetPlayers());
        }
        if (event.si().getTargetCards() != null) {
            targets.addAll(event.si().getTargetCards());
        }
        if (event.si().getTargetStackItems() != null) {
            for (StackItemView targetItem : event.si().getTargetStackItems()) {
                targets.add(targetItem.getSourceCard());
            }
        }
        final Kind kind = event.sa().isSpell() ? Kind.CAST : event.si().isTrigger() ? Kind.TRIGGER : Kind.ACTIVATE;
        return new GameLogEntry(GameLogEntryType.STACK_ADD, messageForLog, event.sa().getHostCard(),
                new GameLogFact(kind, event.si().getActivatingPlayer(), event.sa().getHostCard(), null, targets, 0, 0));
    }

    @Override
    public GameLogEntry visit(GameEventCardModeChosen ev) {
        if (!ev.log()) {
            return null;
        }

        String modeChoiceOutcome;
        if (ev.random()) {
            modeChoiceOutcome = localizer.getMessage("lblLogRandomMode", ev.cardName(), ev.mode());
        } else {
            modeChoiceOutcome = localizer.getMessage("lblLogPlayerChosenModeForCard",
                    ev.player().toString(), ev.mode(), ev.cardName());
        }
        String name = CardTranslation.getTranslatedName(ev.cardName());
        modeChoiceOutcome = TextUtil.fastReplace(modeChoiceOutcome, "CARDNAME", name);
        modeChoiceOutcome = TextUtil.fastReplace(modeChoiceOutcome, "NICKNAME",
                Lang.getInstance().getNickName(name));
        return new GameLogEntry(GameLogEntryType.STACK_RESOLVE, modeChoiceOutcome);
    }

    @Override
    public GameLogEntry visit(GameEventRandomLog ev) {
        return new GameLogEntry(GameLogEntryType.STACK_RESOLVE, ev.message());
    }

    @Override
    public GameLogEntry visit(final GameEventPlayerControl event) {
        final String newLobbyPlayerName = event.newLobbyPlayerName();
        final PlayerView p = event.player();

        final String message;
        if (newLobbyPlayerName == null) {
            message = localizer.getMessage("lblLogPlayerHasRestoredControlThemself", p.getName());
        } else {
            if (newLobbyPlayerName.equals(p.getName())) return null;
            message = localizer.getMessage("lblLogPlayerControlledTargetPlayer", p.getName(), newLobbyPlayerName);
        }
        return new GameLogEntry(GameLogEntryType.PLAYER_CONTROL, message);
    }

    @Override
    public GameLogEntry visit(GameEventTurnPhase ev) {
        PlayerView p = ev.playerTurn();
        return new GameLogEntry(GameLogEntryType.PHASE, ev.phaseDesc() + Lang.getInstance().getPossessedObject(p.getName(), ev.phase().nameForUi));
    }

    @Override
    public GameLogEntry visit(GameEventCardDamaged event) {
        String additionalLog = "";
        if (event.type() == DamageType.Deathtouch) {
            additionalLog = localizer.getMessage("lblDeathtouch");
        }
        if (event.type() == DamageType.M1M1Counters) {
            additionalLog = localizer.getMessage("lblAsM1M1Counters");
        }
        if (event.type() == DamageType.LoyaltyLoss) {
            additionalLog = localizer.getMessage("lblRemovingNLoyaltyCounter", event.amount());
        }
        String message = localizer.getMessage("lblSourceDealsNDamageToDest", event.source(), event.amount(), additionalLog.isEmpty() ? "" : " (" + additionalLog + ")", event.card().toString());
        return new GameLogEntry(GameLogEntryType.DAMAGE, message, event.source(), new GameLogFact(Kind.CARD_DAMAGE, null,
                event.card(), List.of(event.source()), null, event.amount(), event.type().ordinal())); //custom
    }

    /* (non-Javadoc)
     * @see forge.game.event.IGameEventVisitor.Base#visit(forge.game.event.GameEventLandPlayed)
     */
    @Override
    public GameLogEntry visit(GameEventLandPlayed ev) {
        String message = localizer.getMessage("lblLogPlayerPlayedLand", ev.player(), ev.land());
        return new GameLogEntry(GameLogEntryType.LAND, message, ev.land(), GameLogFact.of(Kind.LAND, ev.player(), ev.land())); //custom
    }

    @Override
    public GameLogEntry visit(GameEventTurnBegan event) {
        log.markMatchStartIfNeeded();
        String message = localizer.getMessage("lblLogTurnNOwnerByPlayer", event.turnNumber(), event.turnOwner());
        return new GameLogEntry(GameLogEntryType.TURN, message, null,
                GameLogFact.of(Kind.TURN, event.turnOwner(), null, event.turnNumber(), 0)); //custom
    }

    @Override
    public GameLogEntry visit(GameEventPlayerDamaged ev) {
        String extra = ev.infect() ? localizer.getMessage("lblLogAsPoisonCounters") : "";
        String damageType = ev.combat() ? localizer.getMessage("lblCombat") : localizer.getMessage("lblNonCombat");
        String message = localizer.getMessage("lblLogSourceDealsNDamageOfTypeToDest", ev.source(),
                            ev.amount(), damageType, ev.target(), extra);
        return new GameLogEntry(GameLogEntryType.DAMAGE, message, ev.source(), GameLogFact.of(Kind.PLAYER_DAMAGE,
                ev.target(), ev.source(), ev.amount(), (ev.combat() ? 1 : 0) | (ev.infect() ? 2 : 0))); //custom
    }

    @Override
    public GameLogEntry visit(GameEventPlayerLivesChanged ev) {
        String message = localizer.getMessage("lblLogPlayerLifeChange", ev.player(), ev.oldLives(), ev.newLives());
        return new GameLogEntry(GameLogEntryType.LIFE, message, null,
                GameLogFact.of(Kind.LIFE, ev.player(), null, ev.oldLives(), ev.newLives())); //custom
    }

    @Override
    public GameLogEntry visit(GameEventPlayerPoisoned ev) {
        String message = localizer.getMessage("lblLogPlayerReceivesNPosionCounterFrom",
                            ev.receiver(), ev.amount(), ev.source());
        return new GameLogEntry(GameLogEntryType.DAMAGE, message, null,
                GameLogFact.of(Kind.POISON, ev.receiver(), null, ev.amount(), 0)); //custom
    }

    @Override
    public GameLogEntry visit(GameEventPlayerRadiation ev) {
        String message;
        final int change = ev.change();
        String radCtr = CounterEnumType.RAD.getName().toLowerCase() + " " +
                Localizer.getInstance().getMessage("lblCounter").toLowerCase();
        if (change >= 0) message = localizer.getMessage("lblLogPlayerRadiation",
                ev.receiver().toString(), Lang.nounWithNumeralExceptOne(String.valueOf(change), radCtr),
                ev.source().toString());
        else message = localizer.getMessage("lblLogPlayerRadRemove",
                ev.receiver().toString(), Lang.nounWithNumeralExceptOne(String.valueOf(Math.abs(change)), radCtr));
        return new GameLogEntry(GameLogEntryType.DAMAGE, message);
    }

    @Override
    public GameLogEntry visit(final GameEventAttackersDeclared ev) {
        //custom: one entry per defender, each with its structured form (was one entry with a line per defender)
        GameLogEntry last = null;
        for (GameEntityView k : ev.attackersMap().keySet()) {
            Collection<CardView> attackers = ev.attackersMap().get(k);
            if (attackers == null || attackers.isEmpty()) {
                continue;
            }
            if (last != null) {
                log.add(last);
            }
            last = new GameLogEntry(GameLogEntryType.COMBAT,
                    localizer.getMessage("lblLogPlayerAssignedAttackerToAttackTarget", ev.player(), Lang.joinHomogenous(attackers), k),
                    null, new GameLogFact(Kind.ATTACK, ev.player(), null, new ArrayList<>(attackers), List.of(k), 0, 0));
        }
        return last;
    }

    @Override
    public GameLogEntry visit(final GameEventBlockersDeclared ev) {
        //custom: one entry per attacker, each with its structured form (was one entry with a line per attacker)
        GameLogEntry last = null;
        for (Entry<GameEntityView, Multimap<CardView, CardView>> kv : ev.blockers().entrySet()) {
            GameEntityView defender = kv.getKey();
            Multimap<CardView, CardView> attackers = kv.getValue();
            if (attackers == null || attackers.isEmpty()) {
                continue;
            }

            String controllerName;
            PlayerView defendingPlayer; //custom
            if (defender instanceof CardView c && c.getController() != null) {
                defendingPlayer = c.getCurrentState().isBattle() ? c.getProtectingPlayer() : c.getController();
                controllerName = defendingPlayer.getName();
            } else {
                defendingPlayer = defender instanceof PlayerView p ? p : null;
                controllerName = defender.getName();
            }

            for (final Entry<CardView, Collection<CardView>> att : attackers.asMap().entrySet()) {
                if (last != null) {
                    log.add(last);
                }
                Collection<CardView> blockers = att.getValue();
                final String message;
                final List<CardView> blockerList = new ArrayList<>();
                if (blockers.isEmpty() || Iterables.get(blockers, 0) == att.getKey()) {
                    message = localizer.getMessage("lblLogPlayerDidntBlockAttacker", controllerName, att.getKey());
                } else {
                    message = localizer.getMessage("lblLogPlayerAssignedBlockerToBlockAttacker", controllerName, Lang.joinHomogenous(blockers), att.getKey());
                    blockerList.addAll(blockers);
                }
                last = new GameLogEntry(GameLogEntryType.COMBAT, message, null,
                        new GameLogFact(Kind.BLOCK, defendingPlayer, att.getKey(), blockerList, null, 0, 0));
            }
        }

        return last;
    }

    @Override
    public GameLogEntry visit(GameEventMulligan ev) {
        String message = localizer.getMessage("lblPlayerHasMulliganedDownToNCards").replace("%d", String.valueOf(ev.player().getZoneSize(ZoneType.Hand))).replace("%s", ev.player().toString());
        return new GameLogEntry(GameLogEntryType.MULLIGAN, message, null, GameLogFact.of(Kind.MULLIGAN,
                ev.player(), null, ev.player().getZoneSize(ZoneType.Hand), 0)); //custom
    }

    @Override
    public GameLogEntry visit(GameEventCardForetold ev) {
        return new GameLogEntry(GameLogEntryType.STACK_RESOLVE, ev.toString());
    }

    @Override
    public GameLogEntry visit(GameEventCardPlotted ev) {
        return new GameLogEntry(GameLogEntryType.STACK_RESOLVE, ev.toString(), ev.card());
    }

    @Override
    public GameLogEntry visit(GameEventDoorChanged ev) {
        return new GameLogEntry(GameLogEntryType.STACK_RESOLVE, ev.toString());
    }

    @Override
    public GameLogEntry visit(GameEventCardChangeZone ev) {
        if (ev.from() == null || ev.to() == null) {
            return null;
        }
        final ZoneType from = ev.from().zoneType();
        final ZoneType to = ev.to().zoneType();
        // Log mid-game ante additions (e.g. Contract from Below, Demonic Attorney)
        if (to == ZoneType.Ante && from != ZoneType.Ante) {
            final CardView c = ev.card();
            return new GameLogEntry(GameLogEntryType.ANTE,
                    (c != null ? c.getOwner() + " anted " + c : "a card was anted"));
        }
        // Only log Battlefield -> Graveyard/Exile to avoid duplicating entries
        // already covered by other events (land played, spell cast, discard, etc.)
        if (from != ZoneType.Battlefield || (to != ZoneType.Graveyard && to != ZoneType.Exile)) {
            return null;
        }
        final String cardName = ev.card() != null ? ev.card().toString() : "a card";
        final String message = localizer.getMessage("lblLogZoneChange", cardName, to, from);
        return new GameLogEntry(GameLogEntryType.ZONE_CHANGE, message, ev.card(), GameLogFact.of(
                to == ZoneType.Graveyard ? Kind.DIES : Kind.EXILED, ev.from().player(), ev.card())); //custom
    }

    @Override
    public GameLogEntry visit(GameEventAddLog ev) {
        return new GameLogEntry(ev.type(), ev.message(), ev.sourceCard(), ev.fact()); //custom
    }

    @Subscribe
    public void recieve(GameEvent ev) {
        GameLogEntry le = ev.visit(this);
        if (le != null) {
            log.add(le);
        }
    }
}