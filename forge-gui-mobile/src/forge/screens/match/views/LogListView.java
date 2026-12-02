package forge.screens.match.views;

import java.util.List;

import forge.Graphics;
import forge.toolbox.FScrollPane;

/** A scrolling list of LogDigest lines, drawn like the duel log; the match-end screen shows its summary in one. */
public class LogListView extends FScrollPane {
    public LogListView(List<LogDigest.Line> lines) {
        int index = 0;
        for (LogDigest.Line line : lines) {
            index = line.header ? 0 : index + 1;
            add(new LogRow(line, index % 2 == 0));
        }
    }

    @Override
    protected void drawBackground(Graphics g) {
        g.fillRect(LogRow.BACK, 0, 0, getWidth(), getHeight());
    }

    @Override
    protected ScrollBounds layoutAndGetScrollBounds(float visibleWidth, float visibleHeight) {
        float y = 0;
        for (int i = 0; i < getChildCount(); i++) {
            LogRow row = (LogRow) getChildAt(i);
            float h = row.getPreferredHeight(visibleWidth);
            row.setBounds(0, y, visibleWidth, h);
            y += h;
        }
        return new ScrollBounds(visibleWidth, y);
    }
}
