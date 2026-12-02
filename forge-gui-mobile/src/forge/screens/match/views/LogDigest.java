package forge.screens.match.views;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import forge.card.CardType.CoreType;
import forge.card.CardTypeView;
import forge.game.GameEntityView;
import forge.game.GameView;
import forge.game.GameLogEntry;
import forge.game.GameLogEntryType;
import forge.game.GameLogFact;
import forge.game.GameLogFact.Kind;
import forge.game.card.CardView;
import forge.game.player.PlayerView;
import forge.screens.match.MatchController;
import forge.util.CardTranslation;

/**
 * Turns the game log into short lines grouped by turn, for the duel log (VLog) and the match-end summary:
 * "You cast Lightning Bolt → Hill Giant", "Hill Giant dies", "You take 3 from Goblin Guide (17)".
 * Routine lines (phases, mana, spells resolving after their cast line, unblocked attackers, control changes)
 * are left out unless details are asked for; the log verbosity preference still decides which entry types
 * are shown at all.
 */
public final class LogDigest {
    private LogDigest() { }

    public enum Icon { NONE, CAST, ABILITY, TRIGGER, LAND, ATTACK, BLOCK, DAMAGE, LIFE, DRAW, DIES, EXILE, POISON, HAND, INFO, OUTCOME }

    /** How a piece of text is drawn: who it names, a card (highlighted, tappable), a number, or the target arrow. */
    public enum Tone { PLAIN, DIM, YOU, OPPONENT, CARD, HURT, HEAL, GOLD, ARROW, SEP }

    /** Who a line is about, for its colour bar: the local player, someone else, or nobody. */
    public enum Side { YOU, OPPONENT, NONE }

    public record Span(String text, Tone tone, CardView card) { }

    public static final class Line {
        public final boolean header;
        public final Icon icon;
        public final CardView iconCard;
        public final Side side;
        public final List<Span> spans = new ArrayList<>();
        public int repeat = 1;
        public boolean latest;
        private final Kind kind;
        private final PlayerView player;
        private final List<CardView> drawn = new ArrayList<>();

        Line(boolean header0, Icon icon0, CardView iconCard0, PlayerView subject, Kind kind0) {
            header = header0;
            icon = icon0;
            iconCard = iconCard0;
            side = sideOf(subject);
            kind = kind0;
            player = subject;
        }

        Line add(String text, Tone tone) {
            spans.add(new Span(text, tone, null));
            return this;
        }

        Line card(CardView card) {
            spans.add(new Span(cardName(card), Tone.CARD, card));
            return this;
        }

        Line who(PlayerView p, boolean capital) {
            spans.add(new Span(name(p, capital), toneOf(p), null));
            return this;
        }

        /** The cards this line names, in order, for the card zoom. */
        public List<CardView> cards() {
            List<CardView> result = new ArrayList<>();
            for (Span s : spans) {
                if (s.card() != null && !result.contains(s.card())) {
                    result.add(s.card());
                }
            }
            return result;
        }

        public String plainText() {
            StringBuilder sb = new StringBuilder();
            for (Span s : spans) {
                sb.append(s.tone() == Tone.ARROW ? " -> " : s.tone() == Tone.SEP ? " · " : s.text());
            }
            if (repeat > 1) {
                sb.append(" (x").append(repeat).append(')');
            }
            return sb.toString();
        }
    }

    public static final class Digest {
        public final List<Line> lines = new ArrayList<>();
        /** Lines left out as routine; shown with details on. */
        public int hidden;
        private boolean gameOver;

        public String plainText() {
            StringBuilder sb = new StringBuilder();
            for (Line line : lines) {
                if (line.header) {
                    sb.append(sb.length() == 0 ? "" : "\n").append("== ").append(line.plainText()).append(" ==\n");
                } else {
                    sb.append("  ").append(line.plainText()).append('\n');
                }
            }
            return sb.toString();
        }
    }

    private static final Pattern CARD_ID = Pattern.compile(" \\((H?\\d+)\\)");

    /**
     * @param entries the log in the order it happened (GameLog.getAllEntries)
     * @param types the entry types the verbosity preference shows, or null for all
     * @param details keep the routine lines too
     */
    public static Digest build(List<GameLogEntry> entries, Set<GameLogEntryType> types, boolean details) {
        Digest digest = new Digest();
        //per player: the last line that hurt them and the damage since, which their next life change completes
        Map<Integer, Line> damageLines = new HashMap<>();
        Map<Integer, Integer> damageSums = new HashMap<>();
        for (GameLogEntry entry : entries) {
            if (types != null && !types.contains(entry.type())) {
                continue;
            }
            GameLogFact fact = entry.fact();
            Kind kind = fact == null ? null : fact.kind();
            if (kind == Kind.TURN) {
                digest.lines.add(new Line(true, Icon.NONE, null, fact.player(), kind)
                        .add("Turn " + fact.amount(), Tone.GOLD).add("·", Tone.SEP).who(fact.player(), true));
                damageLines.clear();
                damageSums.clear();
                continue;
            }
            if (!details && isRoutine(entry)) {
                digest.hidden++;
                continue;
            }
            boolean over = entry.type() == GameLogEntryType.GAME_OUTCOME;
            if (digest.lines.isEmpty() || over && !digest.gameOver) {
                //lines before the first turn (mulligans) and the game's outcome get their own header
                digest.gameOver = over;
                digest.lines.add(new Line(true, Icon.NONE, null, null, null).add(over ? "Game over" : "Game start", Tone.GOLD));
            }
            Line last = lastEvent(digest);
            if (kind == Kind.LIFE && fact.player() != null) {
                Line hit = damageLines.remove(fact.player().getId());
                Integer sum = damageSums.remove(fact.player().getId());
                if (hit != null && sum != null && fact.amount() - fact.value() == sum) {
                    hit.add(" (" + fact.value() + ")", Tone.DIM); //"You take 3 from Goblin Guide (17)"
                    continue;
                }
            }
            if (kind == Kind.DRAW && last != null && last.kind == Kind.DRAW && same(last.player, fact.player())) {
                last.drawn.add(fact.card());
                describeDraw(last);
                continue;
            }
            Line line = describe(entry);
            if (line == null) {
                continue;
            }
            boolean repeated = last != null && last.plainText().equals(line.plainText());
            if (kind == Kind.PLAYER_DAMAGE && fact.player() != null) {
                damageSums.merge(fact.player().getId(), fact.amount(), Integer::sum);
                damageLines.put(fact.player().getId(), repeated ? last : line);
            } else if (kind != Kind.CARD_DAMAGE && kind != Kind.LIFE) {
                //combat damage to creatures can come between a player's damage and their life change
                damageLines.clear();
                damageSums.clear();
            }
            if (repeated) {
                last.repeat++;
                continue;
            }
            digest.lines.add(line);
        }
        for (int i = digest.lines.size() - 1; i >= 0; i--) {
            if (!digest.lines.get(i).header) {
                digest.lines.get(i).latest = true;
                break;
            }
        }
        return digest;
    }

    /**
     * The match-end summary: game length, life, damage taken, spells, creatures lost, cards drawn, the biggest
     * hit and the final blow, followed by the turn-by-turn lines.
     */
    public static Digest summarize(GameView game, List<GameLogEntry> entries, Set<GameLogEntryType> types) {
        List<PlayerView> players = new ArrayList<>(game.getPlayers());
        players.sort((a, b) -> Boolean.compare(!isLocal(a), !isLocal(b))); //the local player first
        Map<Integer, int[]> stats = new HashMap<>(); //per player: damage taken, spells cast, creatures lost, cards drawn
        for (PlayerView p : players) {
            stats.put(p.getId(), new int[4]);
        }
        int turns = 0, seconds = -1;
        GameLogFact biggest = null, last = null;
        for (GameLogEntry entry : entries) {
            GameLogFact f = entry.fact();
            if (f == null) {
                continue;
            }
            int[] s = f.player() == null ? null : stats.get(f.player().getId());
            switch (f.kind()) {
                case TURN -> turns = Math.max(turns, f.amount());
                case DURATION -> seconds = f.amount();
                case PLAYER_DAMAGE -> {
                    if (s != null) {
                        s[0] += f.amount();
                    }
                    if (biggest == null || f.amount() > biggest.amount()) {
                        biggest = f;
                    }
                    last = f;
                }
                case CAST -> {
                    if (s != null) {
                        s[1]++;
                    }
                }
                case DIES -> {
                    if (s != null && f.card() != null && f.card().getCurrentState() != null && f.card().getCurrentState().isCreature()) {
                        s[2]++;
                    }
                }
                case DRAW -> {
                    if (s != null) {
                        s[3]++;
                    }
                }
                default -> { }
            }
        }

        Digest digest = new Digest();
        Line title = new Line(true, Icon.NONE, null, null, null).add("Summary", Tone.GOLD);
        title.add("·", Tone.SEP).add(turns == 1 ? "1 turn" : turns + " turns", Tone.PLAIN);
        if (seconds >= 0) {
            title.add("·", Tone.SEP).add(duration(seconds), Tone.PLAIN);
        }
        digest.lines.add(title);

        Line life = new Line(false, Icon.LIFE, null, null, null).add("Life:", Tone.DIM);
        String[] labels = { "Damage taken:", "Spells cast:", "Creatures lost:", "Cards drawn:" };
        Icon[] icons = { Icon.DAMAGE, Icon.CAST, Icon.DIES, Icon.DRAW };
        Line[] rows = new Line[labels.length];
        for (int i = 0; i < labels.length; i++) {
            rows[i] = new Line(false, icons[i], null, null, null).add(labels[i], Tone.DIM);
        }
        for (int n = 0; n < players.size(); n++) {
            PlayerView p = players.get(n);
            String sep = n == 0 ? " " : "·";
            life.add(sep, n == 0 ? Tone.DIM : Tone.SEP).who(p, true).add(" " + p.getLife(), p.getLife() > 0 ? Tone.PLAIN : Tone.HURT);
            for (int i = 0; i < rows.length; i++) {
                rows[i].add(sep, n == 0 ? Tone.DIM : Tone.SEP).who(p, true).add(" " + stats.get(p.getId())[i], Tone.PLAIN);
            }
        }
        digest.lines.add(life);
        for (Line row : rows) {
            digest.lines.add(row);
        }
        if (biggest != null) {
            digest.lines.add(hit("Biggest hit:", biggest));
        }
        if (last != null && last != biggest && game.isGameOver()) {
            digest.lines.add(hit("Final blow:", last));
        }

        //the turns that led there; the outcome lines are already on the screen above
        Set<GameLogEntryType> turnTypes = EnumSet.noneOf(GameLogEntryType.class);
        turnTypes.addAll(types == null ? EnumSet.allOf(GameLogEntryType.class) : types);
        turnTypes.remove(GameLogEntryType.GAME_OUTCOME);
        digest.lines.addAll(build(entries, turnTypes, false).lines);
        for (Line line : digest.lines) {
            line.latest = false;
        }
        return digest;
    }

    /** "Biggest hit: Serra Angel, 4 to Goblin Worker". */
    private static Line hit(String label, GameLogFact f) {
        Line line = new Line(false, Icon.OUTCOME, null, null, null).add(label + " ", Tone.DIM);
        if (f.card() != null) {
            line.card(f.card()).add(", ", Tone.PLAIN);
        }
        return line.add(String.valueOf(f.amount()), Tone.HURT).add(" to ", Tone.PLAIN).who(f.player(), false);
    }

    private static Line lastEvent(Digest digest) {
        if (digest.lines.isEmpty()) {
            return null;
        }
        Line last = digest.lines.get(digest.lines.size() - 1);
        return last.header ? null : last;
    }

    /** Lines that only repeat what other lines say, or say nothing a player needs. */
    private static boolean isRoutine(GameLogEntry entry) {
        switch (entry.type()) {
            case PHASE, MANA, PLAYER_CONTROL, MATCH_RESULTS:
                return true;
            default:
                break;
        }
        GameLogFact fact = entry.fact();
        if (fact == null) {
            return false;
        }
        return switch (fact.kind()) {
            case RESOLVE -> fact.value() == 0; //the cast line already said it, the damage/dies lines say what it did
            case BLOCK -> fact.cards().isEmpty(); //unblocked: the damage line says so
            case PLAYER_DAMAGE -> (fact.value() & 2) != 0; //infect: the poison line says so
            case LAST_TURN -> true;
            default -> false;
        };
    }

    private static Line describe(GameLogEntry entry) {
        GameLogFact f = entry.fact();
        if (f == null) {
            String text = CARD_ID.matcher(entry.message()).replaceAll("").replace("[", "").replace("]", "").trim();
            if (text.isEmpty()) {
                return null;
            }
            boolean dim = entry.type() == GameLogEntryType.PHASE || entry.type() == GameLogEntryType.MANA
                    || entry.type() == GameLogEntryType.PLAYER_CONTROL || entry.type() == GameLogEntryType.MATCH_RESULTS;
            return new Line(false, Icon.INFO, null, null, null).add(text, dim ? Tone.DIM : Tone.PLAIN);
        }
        PlayerView p = f.player();
        switch (f.kind()) {
            case CAST:
                return targets(new Line(false, Icon.CAST, f.card(), p, f.kind())
                        .who(p, true).add(verb(p, " cast ", " casts "), Tone.PLAIN).card(f.card()), f.targets());
            case ACTIVATE:
                return targets(new Line(false, Icon.ABILITY, f.card(), p, f.kind())
                        .who(p, true).add(verb(p, " activate ", " activates "), Tone.PLAIN).card(f.card()), f.targets());
            case TRIGGER:
                return targets(new Line(false, Icon.TRIGGER, f.card(), p, f.kind())
                        .card(f.card()).add(" triggers", Tone.PLAIN), f.targets());
            case RESOLVE:
                return new Line(false, f.value() != 0 ? Icon.INFO : Icon.CAST, f.card(), controller(f.card()), f.kind())
                        .card(f.card()).add(f.value() != 0 ? " fizzles" : " resolves", f.value() != 0 ? Tone.HURT : Tone.DIM);
            case LAND:
                return new Line(false, Icon.LAND, f.card(), p, f.kind())
                        .who(p, true).add(verb(p, " play ", " plays "), Tone.PLAIN).card(f.card());
            case ATTACK: {
                Line line = new Line(false, Icon.ATTACK, null, p, f.kind()).who(p, true).add(verb(p, " attack ", " attacks "), Tone.PLAIN);
                for (GameEntityView defender : f.targets()) {
                    entity(line, defender);
                }
                line.add(" with ", Tone.PLAIN);
                return cardList(line, f.cards());
            }
            case BLOCK:
                if (f.cards().isEmpty()) {
                    return new Line(false, Icon.BLOCK, null, controller(f.card()), f.kind()).card(f.card()).add(" is unblocked", Tone.DIM);
                }
                return cardList(new Line(false, Icon.BLOCK, null, p, f.kind()), f.cards())
                        .add(f.cards().size() == 1 ? " blocks " : " block ", Tone.PLAIN).card(f.card());
            case PLAYER_DAMAGE: {
                Line line = new Line(false, Icon.DAMAGE, null, p, f.kind()).who(p, true)
                        .add(verb(p, " take ", " takes "), Tone.PLAIN).add(String.valueOf(f.amount()), Tone.HURT);
                if (f.card() != null) {
                    line.add(" from ", Tone.PLAIN).card(f.card());
                }
                return line;
            }
            case CARD_DAMAGE: {
                CardView source = f.cards().isEmpty() ? null : f.cards().get(0);
                Line line = new Line(false, Icon.DAMAGE, null, controller(source), f.kind());
                if (source != null) {
                    line.card(source).add(" deals ", Tone.PLAIN);
                }
                line.add(String.valueOf(f.amount()), Tone.HURT).add(" to ", Tone.PLAIN).card(f.card());
                if (f.value() == 1) {
                    line.add(" as -1/-1 counters", Tone.DIM);
                } else if (f.value() == 2) {
                    line.add(" (deathtouch)", Tone.DIM);
                }
                return line;
            }
            case LIFE: {
                int change = f.value() - f.amount();
                if (change == 0) {
                    return null;
                }
                return new Line(false, Icon.LIFE, null, p, f.kind()).who(p, true)
                        .add(change > 0 ? verb(p, " gain ", " gains ") : verb(p, " lose ", " loses "), Tone.PLAIN)
                        .add(String.valueOf(Math.abs(change)), change > 0 ? Tone.HEAL : Tone.HURT)
                        .add(" (" + f.value() + ")", Tone.DIM);
            }
            case POISON: {
                Line line = new Line(false, Icon.POISON, null, p, f.kind()).who(p, true)
                        .add(verb(p, " get ", " gets "), Tone.PLAIN).add(f.amount() + " poison", Tone.HURT);
                if (f.card() != null) {
                    line.add(" from ", Tone.PLAIN).card(f.card());
                }
                return line;
            }
            case DIES: {
                Line line = new Line(false, Icon.DIES, null, p, f.kind()).card(f.card());
                boolean creature = f.card() != null && f.card().getCurrentState() != null && f.card().getCurrentState().isCreature();
                return line.add(creature ? " dies" : " goes to the graveyard", Tone.PLAIN);
            }
            case EXILED:
                return new Line(false, Icon.EXILE, null, p, f.kind()).card(f.card()).add(" is exiled", Tone.PLAIN);
            case DRAW: {
                Line line = new Line(false, Icon.DRAW, null, p, f.kind());
                line.drawn.add(f.card());
                describeDraw(line);
                return line;
            }
            case MULLIGAN:
                return new Line(false, Icon.HAND, null, p, f.kind()).who(p, true)
                        .add(verb(p, " mulligan to ", " mulligans to ") + f.amount(), Tone.PLAIN);
            case OUTCOME:
                return new Line(false, Icon.OUTCOME, null, null, f.kind()).add(entry.message(), Tone.GOLD);
            case DURATION:
                return new Line(false, Icon.INFO, null, null, f.kind()).add("Match time " + duration(f.amount()), Tone.DIM);
            default:
                return new Line(false, Icon.INFO, null, p, f.kind()).add(CARD_ID.matcher(entry.message()).replaceAll(""), Tone.PLAIN);
        }
    }

    /** "You draw Shock and Island" for your own visible cards, "Goblin Worker draws 2 cards" otherwise. */
    private static void describeDraw(Line line) {
        line.spans.clear();
        line.who(line.player, true).add(verb(line.player, " draw ", " draws "), Tone.PLAIN);
        boolean named = isYou(line.player);
        for (CardView c : line.drawn) {
            named &= c != null && MatchController.instance.mayView(c);
        }
        if (named) {
            cardList(line, line.drawn);
        } else {
            line.add(line.drawn.size() == 1 ? "a card" : line.drawn.size() + " cards", Tone.PLAIN);
        }
    }

    private static Line targets(Line line, List<GameEntityView> targets) {
        if (targets.isEmpty()) {
            return line;
        }
        line.add(" → ", Tone.ARROW);
        for (int i = 0; i < targets.size(); i++) {
            if (i > 0) {
                line.add(", ", Tone.PLAIN);
            }
            entity(line, targets.get(i));
        }
        return line;
    }

    private static void entity(Line line, GameEntityView entity) {
        if (entity instanceof PlayerView p) {
            line.who(p, false);
        } else if (entity instanceof CardView c) {
            line.card(c);
        }
    }

    private static Line cardList(Line line, List<CardView> cards) {
        for (int i = 0; i < cards.size(); i++) {
            if (i > 0) {
                line.add(i == cards.size() - 1 ? " and " : ", ", Tone.PLAIN);
            }
            line.card(cards.get(i));
        }
        return line;
    }

    static String duration(int seconds) {
        int minutes = seconds / 60;
        return minutes >= 60 ? (minutes / 60) + "h " + (minutes % 60) + "m" : minutes + "m " + (seconds % 60) + "s";
    }

    /** True when exactly one player sits at this device and it is p: that player reads as "You". */
    public static boolean isYou(PlayerView p) {
        if (p == null || MatchController.instance == null) {
            return false;
        }
        Set<PlayerView> locals = MatchController.instance.getLocalPlayers();
        return locals.size() == 1 && locals.iterator().next().getId() == p.getId();
    }

    private static boolean isLocal(PlayerView p) {
        if (p == null || MatchController.instance == null) {
            return false;
        }
        for (PlayerView local : MatchController.instance.getLocalPlayers()) {
            if (local.getId() == p.getId()) {
                return true;
            }
        }
        return false;
    }

    static Side sideOf(PlayerView p) {
        return p == null ? Side.NONE : isLocal(p) ? Side.YOU : Side.OPPONENT;
    }

    private static Tone toneOf(PlayerView p) {
        return isLocal(p) ? Tone.YOU : Tone.OPPONENT;
    }

    public static String name(PlayerView p, boolean capital) {
        if (p == null) {
            return "?";
        }
        return isYou(p) ? (capital ? "You" : "you") : p.getName();
    }

    private static String verb(PlayerView p, String you, String other) {
        return isYou(p) ? you : other;
    }

    private static boolean same(PlayerView a, PlayerView b) {
        return a != null && b != null && a.getId() == b.getId();
    }

    private static PlayerView controller(CardView c) {
        return c == null ? null : c.getController();
    }

    public static String cardName(CardView c) {
        if (c == null) {
            return "a card";
        }
        if (c.isFaceDown() && !MatchController.instance.mayView(c)) {
            return "a face-down card";
        }
        String name = c.getName();
        if ((name == null || name.isEmpty()) && c.getCurrentState() != null) {
            name = c.getCurrentState().getName();
        }
        return name == null || name.isEmpty() ? "a card" : CardTranslation.getTranslatedName(name);
    }

    private static final CoreType[] TYPE_ORDER = { CoreType.Creature, CoreType.Planeswalker, CoreType.Battle,
            CoreType.Instant, CoreType.Sorcery, CoreType.Artifact, CoreType.Enchantment, CoreType.Land };

    /** The type a cast line's icon shows: creature first, then the other permanent and spell types. */
    public static CoreType mainType(CardView c) {
        if (c == null || c.getCurrentState() == null || c.getCurrentState().getType() == null) {
            return null;
        }
        CardTypeView type = c.getCurrentState().getType();
        for (CoreType t : TYPE_ORDER) {
            if (type.hasType(t)) {
                return t;
            }
        }
        return null;
    }
}
