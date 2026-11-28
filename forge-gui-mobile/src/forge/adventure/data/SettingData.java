package forge.adventure.data;

import java.util.HashMap;

/**
 * Data class that will be used to read Json configuration files
 * SettingData
 * contains settings outside of the chosen adventure
 */
public class SettingData {

	public int width;
    public int height;
    public String plane;
    public boolean fullScreen;
    public String videomode;
    public String lastActiveSave;
    // Legacy ratio adjustments, no longer used (cards keep their ratio automatically). Kept so older settings.json files still parse.
    public Float rewardCardAdj;
    public Float cardTooltipAdj;
    public Float rewardCardAdjLandscape;
    public Float cardTooltipAdjLandscape;
    public boolean dayNightBG;
    public boolean disableWinLose;
    public boolean disableNotForSale;
    public boolean showShopOverlay;
    public boolean useAllCardVariants;
    public boolean disableCrackedItems;
    // custom: the player's items and blessings don't change duels (no extra cards, life or hand size)
    public boolean fairDuels = true;
    // custom: tougher enemies (arena, challenge, enemies beaten past their own decks) use Forge AI-tested decks
    public boolean geneticEnemyDecks = true;
    // read only to move it to the excluded sets, since an unknown field would reset every setting
    public boolean excludeAlchemyVariants;
    public boolean generateLDADecks;
    public boolean bindEquipmentLoadoutsToDecks;
    public boolean drawChevronsToHiddenEnemiesInClearQuest;
    public boolean preferEraMatchedTokenArt;
    // Preserve explicitly stored global choices from the original background settings.
    public Boolean enableExtraBattleBackgrounds;
    public HashMap<String, Boolean> extraBattleBackgroundsByPlane = new HashMap<>();
    public HashMap<String, String> battleBackgroundSources = new HashMap<>();
    public HashMap<String, Boolean> useCustomBattleBackgroundSources = new HashMap<>();
}
