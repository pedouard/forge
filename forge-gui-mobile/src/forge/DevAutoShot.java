package forge;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Development aid: when the environment variable FORGE_AUTOSHOT_DIR is set, saves a
 * downscaled screenshot of the game every few seconds into that folder (rotating
 * shot_000..shot_059.png plus latest.png). Does nothing otherwise, so normal installs
 * are unaffected.
 */
public final class DevAutoShot {
    private static final String DIR = System.getenv("FORGE_AUTOSHOT_DIR");
    private static final long INTERVAL_MS = 4000;
    private static final int SLOTS = 60;
    private static final ExecutorService IO = DIR == null ? null : Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "DevAutoShot");
        t.setDaemon(true);
        return t;
    });
    private static long next;
    private static int index;

    static {
        if (DIR != null) {
            //Forge renders only on demand; keep frames coming so commands are read and screenshots taken while idle
            Thread pump = new Thread(() -> {
                while (true) {
                    try { Thread.sleep(400); } catch (InterruptedException e) { return; }
                    if (Gdx.graphics != null) Gdx.graphics.requestRendering();
                }
            }, "DevAutoShot-pump");
            pump.setDaemon(true);
            pump.start();
        }
    }

    private DevAutoShot() { }

    private static long nextCmdCheck;

    /**
     * Executes commands written to DIR/cmd.txt (one per line), then deletes the file:
     *   click X Y      tap at screenshot coordinates (the saved images' pixel space)
     *   scroll X Y N   mouse wheel N steps at X Y (positive scrolls down, e.g. a settings list)
     *   key NAME       press a libGDX key (Input.Keys name, e.g. ENTER, ESCAPE, UP, F9, SPACE)
     *   type TEXT      type characters
     *   console CMD    run an adventure console command (e.g. "spawn enemy Goblin")
     *   shot           take a screenshot on the next frame
     */
    private static void pollCommands(long now) {
        if (now < nextCmdCheck) return;
        nextCmdCheck = now + 500;
        FileHandle f = new FileHandle(DIR).child("cmd.txt");
        if (!f.exists()) return;
        String[] lines = f.readString().split("\\r?\\n");
        f.delete();
        com.badlogic.gdx.InputProcessor in = Gdx.input.getInputProcessor();
        float sx = Gdx.graphics.getWidth() / (float) Math.min(1920, Gdx.graphics.getBackBufferWidth());
        float sy = Gdx.graphics.getHeight() / (float) Math.round(Gdx.graphics.getBackBufferHeight() * (Math.min(1920, Gdx.graphics.getBackBufferWidth()) / (float) Gdx.graphics.getBackBufferWidth()));
        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] p = line.split("\\s+", 2);
            String arg = p.length > 1 ? p[1] : "";
            try {
                switch (p[0].toLowerCase()) {
                    case "click": {
                        String[] xy = arg.split("[ ,]+");
                        int x = Math.round(Float.parseFloat(xy[0]) * sx), y = Math.round(Float.parseFloat(xy[1]) * sy);
                        clickNs = System.nanoTime(); clickView = currentView(); clickWhat = "click " + arg.trim() + " on " + (clickView == null ? "null" : clickView.getClass().getSimpleName());
                        if (in != null) { in.mouseMoved(x, y); in.touchDown(x, y, 0, 0); in.touchUp(x, y, 0, 0); }
                        break;
                    }
                    case "move": { //move X Y: mouse moves to X Y without clicking (hover)
                        String[] xy = arg.split("[ ,]+");
                        if (in != null) { in.mouseMoved(Math.round(Float.parseFloat(xy[0]) * sx), Math.round(Float.parseFloat(xy[1]) * sy)); }
                        break;
                    }
                    case "scroll": { //scroll X Y N: mouse wheel N steps at X Y, positive scrolls down
                        String[] a = arg.split("[ ,]+");
                        int x = Math.round(Float.parseFloat(a[0]) * sx), y = Math.round(Float.parseFloat(a[1]) * sy);
                        if (in != null) { in.mouseMoved(x, y); in.scrolled(0, a.length > 2 ? Float.parseFloat(a[2]) : 1f); }
                        break;
                    }
                    case "key": {
                        int code = com.badlogic.gdx.Input.Keys.valueOf(arg.trim().toUpperCase().replace('_', ' '));
                        if (code < 0) code = com.badlogic.gdx.Input.Keys.valueOf(arg.trim());
                        clickNs = System.nanoTime(); clickView = currentView(); clickWhat = "key " + arg.trim() + " on " + (clickView == null ? "null" : clickView.getClass().getSimpleName());
                        if (in != null && code >= 0) { in.keyDown(code); in.keyUp(code); }
                        break;
                    }
                    case "press": { //press X Y MS: hold the pointer down at X Y for MS milliseconds
                        String[] a = arg.split("[ ,]+");
                        final int x = Math.round(Float.parseFloat(a[0]) * sx), y = Math.round(Float.parseFloat(a[1]) * sy);
                        final float secs = (a.length > 2 ? Integer.parseInt(a[2]) : 1500) / 1000f;
                        if (in != null) {
                            in.mouseMoved(x, y);
                            in.touchDown(x, y, 0, 0);
                            final com.badlogic.gdx.InputProcessor target = in;
                            com.badlogic.gdx.utils.Timer.schedule(new com.badlogic.gdx.utils.Timer.Task() {
                                @Override public void run() { Gdx.app.postRunnable(() -> target.touchUp(x, y, 0, 0)); }
                            }, secs);
                        }
                        break;
                    }
                    case "hold": { //hold KEY MS
                        String[] a = arg.split("\\s+");
                        final int code = com.badlogic.gdx.Input.Keys.valueOf(a[0].toUpperCase());
                        final float secs = (a.length > 1 ? Integer.parseInt(a[1]) : 1000) / 1000f;
                        if (in != null && code >= 0) {
                            in.keyDown(code);
                            final com.badlogic.gdx.InputProcessor target = in;
                            com.badlogic.gdx.utils.Timer.schedule(new com.badlogic.gdx.utils.Timer.Task() {
                                @Override public void run() { Gdx.app.postRunnable(() -> target.keyUp(code)); }
                            }, secs);
                        }
                        break;
                    }
                    case "type":
                        if (in != null) for (char c : arg.toCharArray()) in.keyTyped(c);
                        break;
                    case "console":
                        System.out.println("DevAutoShot console> " + arg + " => "
                                + forge.adventure.stage.ConsoleCommandInterpreter.getInstance().command(arg));
                        break;
                    case "gamestate": { //gamestate FILE: apply a Forge game-state file (dev-mode format) to the running duel
                        forge.gamemodes.match.HostedMatch hm = forge.screens.match.MatchController.getHostedMatch();
                        if (hm == null || hm.getGame() == null) { System.err.println("DevAutoShot: no duel running"); break; }
                        forge.game.GameState state = new forge.game.GameState();
                        try (java.io.FileInputStream stateIn = new java.io.FileInputStream(arg.trim())) { state.parse(stateIn); }
                        state.applyToGame(hm.getGame());
                        System.out.println("DevAutoShot gamestate applied: " + arg);
                        break;
                    }
                    case "shot":
                        next = 0;
                        break;
                    default:
                        System.err.println("DevAutoShot: unknown command " + line);
                }
            } catch (Throwable t) {
                System.err.println("DevAutoShot: command failed: " + line + " : " + t);
            }
        }
        next = Math.min(next, now + 600); //show the result soon
    }

    // frame timing: CPU time spent in Forge.render(), aggregated and logged every 2s
    private static long frameStartNs, statStart, sumNs, maxNs, frames, renderCalls;
    public static void frameStart() {
        if (DIR != null) frameStartNs = System.nanoTime();
    }
    // click latency: time from an injected click until the visible screen/scene changes
    private static long clickNs; private static Object clickView; private static String clickWhat;
    private static Object currentView() {
        Object s = Forge.getCurrentScreen();
        return s != null ? s : Forge.getCurrentScene();
    }
    private static void recordFrame() {
        Gdx.gl.glFinish(); //include GPU work in the frame time
        if (clickNs != 0) {
            Object v = currentView();
            long waited = System.nanoTime() - clickNs;
            if (v != clickView || waited > 3_000_000_000L) {
                String line = String.format(java.util.Locale.US, "%d LATENCY %s -> %s %.1fms%n", System.currentTimeMillis(), clickWhat,
                        v == null ? "null" : v.getClass().getSimpleName(), waited / 1e6);
                try { new FileHandle(DIR).child("timing.txt").writeString(line, true); } catch (Throwable ignored) { }
                clickNs = 0;
            }
        }
        long d = System.nanoTime() - frameStartNs;
        sumNs += d; maxNs = Math.max(maxNs, d); frames++;
        long now = System.currentTimeMillis();
        if (statStart == 0) statStart = now;
        if (now - statStart >= 2000 && frames > 0) {
            String screen = Forge.getCurrentScreen() == null ? "Adventure" : Forge.getCurrentScreen().getClass().getSimpleName();
            String line = String.format(java.util.Locale.US, "%d %s frames=%d avgMs=%.2f maxMs=%.2f%n", now, screen, frames, sumNs / 1e6 / frames, maxNs / 1e6);
            try { new FileHandle(DIR).child("timing.txt").writeString(line, true); } catch (Throwable ignored) { }
            statStart = now; sumNs = 0; maxNs = 0; frames = 0;
        }
    }

    /** Call once per frame after everything is drawn. */
    public static void frame() {
        if (DIR == null) return;
        recordFrame();
        long now = System.currentTimeMillis();
        pollCommands(now);
        if (now < next) return;
        next = now + INTERVAL_MS;
        final int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
        if (w <= 0 || h <= 0) return;
        final Pixmap frame = Pixmap.createFromFrameBuffer(0, 0, w, h);
        final String screen = Forge.getCurrentScreen() == null ? "Adventure" : Forge.getCurrentScreen().getClass().getSimpleName();
        final int slot = index++ % SLOTS;
        IO.submit(() -> {
            try {
                int tw = Math.min(1920, w), th = Math.round(h * (tw / (float) w));
                Pixmap scaled = new Pixmap(tw, th, Pixmap.Format.RGB888);
                scaled.setBlending(Pixmap.Blending.None);
                scaled.setFilter(Pixmap.Filter.BiLinear);
                scaled.drawPixmap(frame, 0, 0, w, h, 0, 0, tw, th);
                Pixmap flipped = new Pixmap(tw, th, Pixmap.Format.RGB888);
                flipped.setBlending(Pixmap.Blending.None);
                for (int y = 0; y < th; y++) flipped.drawPixmap(scaled, 0, y, tw, 1, 0, th - 1 - y, tw, 1);
                FileHandle dir = new FileHandle(DIR);
                dir.mkdirs();
                PixmapIO.writePNG(dir.child(String.format("shot_%03d.png", slot)), flipped);
                PixmapIO.writePNG(dir.child("latest.png"), flipped);
                dir.child("latest.txt").writeString(System.currentTimeMillis() + " " + screen + " shot_" + String.format("%03d", slot) + "\n", true);
                scaled.dispose();
                flipped.dispose();
            } catch (Throwable t) {
                System.err.println("DevAutoShot: " + t);
            } finally {
                frame.dispose();
            }
        });
    }
}
