package com.rocom.nearby.entity;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.rocom.nearby.R;
import com.rocom.nearby.capture.NearbyAlertNotification;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

public final class NearbyListView extends LinearLayout {

    private static final int PADDING_DP = 12;
    private static final int CHIP_TEXT_SP = 10;
    private static final int CHIP_GAP_DP = 4;
    private final ArrayList<Row> rows = new ArrayList<>();
    private final ArrayList<PlayerCard> playerCards = new ArrayList<>();
    @Nullable
    private OnPlayerClickListener playerListener;
    private final String[] bearings;
    private TextView countView;
    private LinearLayout rowContainer;
    @Nullable
    private OnEntityClickListener entityListener;
    @Nullable
    private Row firstRow;
    private boolean publishesAlerts = true;
    private boolean headFlush;

    public NearbyListView(Context context) {
        this(context, null);
    }

    public NearbyListView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public NearbyListView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);
        setBackgroundResource(R.drawable.bg_content);
        applyContentPadding();
        bearings = getResources().getStringArray(R.array.direction);
        setVisibility(GONE);
    }

    public interface OnEntityClickListener {
        void onEntityClick(NearbyEntity entity);
    }

    public interface OnPlayerClickListener {
        void onPlayerClick(NearbyPlayer player);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        resolveChildren();
    }

    private void resolveChildren() {
        if (countView == null)
            countView = findViewById(R.id.nearby_count);
        if (rowContainer == null)
            rowContainer = findViewById(R.id.nearby_rows);
    }

    public void setOnEntityClickListener(@Nullable OnEntityClickListener listener) {
        if (entityListener == listener) return;
        entityListener = listener;
        for (int i = 0; i < rows.size(); i++)
            rows.get(i).applyClick();
    }

    public void setOnPlayerClickListener(@Nullable OnPlayerClickListener listener) {
        if (playerListener == listener) return;
        playerListener = listener;
        for (int i = 0; i < playerCards.size(); i++)
            playerCards.get(i).applyClick();
    }

    public void setAlertPublishing(boolean enabled) {
        publishesAlerts = enabled;
    }

    public void setHeadFlush(boolean flush) {
        if (headFlush == flush) return;
        headFlush = flush;
        applyContentPadding();
        for (int i = 0; i < rows.size(); i++)
            rows.get(i).applyTopMargin(headFlush && rows.get(i) == firstRow);
    }

    private void applyContentPadding() {
        int side = dp(PADDING_DP);
        setPadding(side, headFlush ? 0 : side, side, headFlush ? 0 : side);
    }

    public int getVisibleCardCount() {
        resolveChildren();
        if (rowContainer == null)
            return 0;
        int visible = 0;
        int count = rowContainer.getChildCount();
        for (int i = 0; i < count; i++) {
            if (rowContainer.getChildAt(i).getVisibility() == VISIBLE)
                visible++;
        }
        return visible;
    }

    public void bind(@Nullable List<NearbyEntity> entities, @Nullable List<NearbyPlayer> players, double selfX, double selfY) {
        resolveChildren();
        if (rowContainer == null) {
            setVisibility(GONE);
            if (publishesAlerts)
                NearbyAlertNotification.releaseAll(getContext());
            return;
        }
        boolean hasSelf = Double.isFinite(selfX) && Double.isFinite(selfY);
        ArrayList<Item> special = new ArrayList<>();
        ArrayList<Item> merged = new ArrayList<>();
        if (entities != null) {
            for (int i = 0; i < entities.size(); i++) {
                NearbyEntity entity = entities.get(i);
                if (entity == null || (!hasSelf && !entity.fighting))
                    continue;
                Item item = Item.ofEntity(entity, selfX, selfY, hasSelf);
                if (isSpecial(entity))
                    special.add(item);
                else merged.add(item);
            }
        }
        if (players != null) {
            for (int i = 0; i < players.size(); i++) {
                NearbyPlayer player = players.get(i);
                if (player != null)
                    merged.add(Item.ofPlayer(player, selfX, selfY, hasSelf));
            }
        }
        if (special.isEmpty() && merged.isEmpty()) {
            hideRowsFrom(0);
            hidePlayerCardsFrom(0);
            firstRow = null;
            setVisibility(GONE);
            if (publishesAlerts)
                NearbyAlertNotification.releaseAll(getContext());
            return;
        }
        Collections.sort(merged, (left, right) -> Double.compare(left.distance, right.distance));
        ArrayList<String> alerts = new ArrayList<>();
        ArrayList<View> display = new ArrayList<>(special.size() + merged.size());
        ArrayList<Row> displayRows = new ArrayList<>(special.size() + merged.size());
        int shownEntities = 0;
        int shownPlayers = 0;
        for (int i = 0; i < special.size(); i++) {
            Row row = rowAt(shownEntities++);
            row.bind(special.get(i).entity, selfX, selfY, publishesAlerts ? alerts : null);
            display.add(row.root);
            displayRows.add(row);
        }
        for (int i = 0; i < merged.size(); i++) {
            Item item = merged.get(i);
            if (item.entity != null) {
                Row row = rowAt(shownEntities++);
                row.bind(item.entity, selfX, selfY, publishesAlerts ? alerts : null);
                display.add(row.root);
                displayRows.add(row);
            } else {
                PlayerCard card = playerCardAt(shownPlayers++);
                card.bind(item.player, selfX, selfY, hasSelf);
                display.add(card.root);
                displayRows.add(null);
            }
        }
        hideRowsFrom(shownEntities);
        hidePlayerCardsFrom(shownPlayers);
        applyOrder(display);
        applyDisplayMargins(displayRows);
        if (publishesAlerts)
            NearbyAlertNotification.retain(getContext(), alerts);
        if (countView != null)
            countView.setText(getContext().getString(R.string.nearby_count, shownEntities, shownPlayers));
        setVisibility(VISIBLE);
    }

    public void bind(@Nullable List<NearbyEntity> entities, double selfX, double selfY) {
        bind(entities, null, selfX, selfY);
    }

    private static boolean isSpecial(NearbyEntity entity) {
        return entity.fighting || !entity.badges.isEmpty();
    }

    private void applyOrder(List<View> display) {
        for (int i = 0; i < display.size(); i++) {
            View child = display.get(i);
            if (child.getParent() == rowContainer)
                rowContainer.removeView(child);
            rowContainer.addView(child, i);
        }
    }

    private void applyDisplayMargins(List<Row> displayRows) {
        firstRow = null;
        for (int i = 0; i < displayRows.size(); i++) {
            Row row = displayRows.get(i);
            if (row == null)
                continue;
            if (i == 0)
                firstRow = row;
            row.applyTopMargin(headFlush && i == 0);
        }
    }

    private void hideRowsFrom(int firstHidden) {
        for (int i = firstHidden; i < rows.size(); i++)
            rows.get(i).root.setVisibility(GONE);
    }

    private void hidePlayerCardsFrom(int firstHidden) {
        for (int i = firstHidden; i < playerCards.size(); i++)
            playerCards.get(i).root.setVisibility(GONE);
    }

    private Row rowAt(int index) {
        while (rows.size() <= index) {
            View view = LayoutInflater.from(getContext()).inflate(R.layout.entity, rowContainer, false);
            rowContainer.addView(view);
            rows.add(new Row(view));
        }
        return rows.get(index);
    }

    private PlayerCard playerCardAt(int index) {
        while (playerCards.size() <= index) {
            View view = LayoutInflater.from(getContext()).inflate(R.layout.player, rowContainer, false);
            rowContainer.addView(view);
            playerCards.add(new PlayerCard(view));
        }
        return playerCards.get(index);
    }

    private static int topMarginOf(View view) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        return params instanceof LinearLayout.LayoutParams ? ((LinearLayout.LayoutParams) params).topMargin : 0;
    }

    private static final class Item {

        @Nullable
        final NearbyEntity entity;
        @Nullable
        final NearbyPlayer player;
        final double distance;

        private Item(@Nullable NearbyEntity entity, @Nullable NearbyPlayer player, double distance) {
            this.entity = entity;
            this.player = player;
            this.distance = distance;
        }

        static Item ofEntity(NearbyEntity entity, double selfX, double selfY, boolean hasSelf) {
            double distance = Double.MAX_VALUE;
            if (hasSelf && Double.isFinite(entity.worldX) && Double.isFinite(entity.worldY))
                distance = Math.hypot(entity.worldX - selfX, entity.worldY - selfY);
            return new Item(entity, null, distance);
        }

        static Item ofPlayer(NearbyPlayer player, double selfX, double selfY, boolean hasSelf) {
            double distance = Double.MAX_VALUE;
            if (hasSelf && player.hasPosition())
                distance = Math.hypot(player.worldX - selfX, player.worldY - selfY);
            return new Item(null, player, distance);
        }
    }

    private final class PlayerCard {

        final View root;
        final TextView name;
        final ImageView gender;
        final TextView level;
        final TextView bearing;
        final TextView distance;
        @Nullable
        NearbyPlayer current;

        PlayerCard(View view) {
            root = view;
            name = view.findViewById(R.id.player_name);
            gender = view.findViewById(R.id.player_gender);
            level = view.findViewById(R.id.player_level);
            bearing = view.findViewById(R.id.player_bearing);
            distance = view.findViewById(R.id.player_distance);
        }

        void bind(NearbyPlayer player, double selfX, double selfY, boolean hasSelf) {
            current = player;
            root.setVisibility(VISIBLE);
            if (name != null)
                name.setText(player.displayName());
            if (gender != null) {
                if (player.hasGender()) {
                    gender.setVisibility(VISIBLE);
                    gender.setImageResource(player.isMale() ? R.drawable.male : R.drawable.female);
                } else gender.setVisibility(GONE);
            }
            if (level != null) {
                if (player.hasLevel()) {
                    level.setVisibility(VISIBLE);
                    level.setText(getContext().getString(R.string.nearby_level, player.level));
                } else level.setVisibility(GONE);
            }
            boolean showDistance = hasSelf && player.hasPosition();
            double dx = player.worldX - selfX;
            double dy = player.worldY - selfY;
            if (bearing != null) {
                if (showDistance) {
                    bearing.setVisibility(VISIBLE);
                    bearing.setText(bearingText(NearbyEntityFormat.bearingIndex(dx, dy)));
                } else bearing.setVisibility(GONE);

            }
            if (distance != null) {
                if (showDistance) {
                    distance.setVisibility(VISIBLE);
                    distance.setText(NearbyEntityFormat.distance(NearbyEntityFormat.distanceMeters(dx, dy)));
                } else distance.setVisibility(GONE);
            }
            applyClick();
        }

        void applyClick() {
            final NearbyPlayer target = current;
            root.setOnClickListener(playerListener == null || target == null ? null : view -> playerListener.onPlayerClick(target));
        }
    }

    public static final int BATTLE_PREPARATION = 10273;
    public static final int BATTLE_PREPARATION_BOSS = 2033697;
    public static final int BATTLE_PREPARATION_TIMED = 2081;
    public static final int BATTLE_PREPARATION_MULTI = 10241;
    public static final int BATTLE_PREPARATION_PVP = 2049;
    public static final int BATTLE_FIGHTING = 4204837;
    public static final int BATTLE_FIGHTING_BOSS = 4196645;
    public static final int BATTLE_FIGHTING_TIMED = 4196641;
    public static final int BATTLE_FIGHTING_MULTI = 4204805;
    public static final int BATTLE_FIGHTING_STORY = 4196613;
    public static final int BATTLE_FIGHTING_DRAGON = 4204549;
    public static final int BATTLE_FIGHTING_DRAGON_2 = 4204581;
    public static final int BATTLE_FIGHTING_BAN_SWAP = 4262181;
    public static final int BATTLE_SUBSTITUTE = 4204801;
    public static final int BATTLE_SUBSTITUTE_BOSS = 4196385;
    public static final int BATTLE_SUBSTITUTE_STORY = 4196609;
    public static final int BATTLE_DIZZINESS = 6228257;
    public static final int BATTLE_WAITING_SWAP = 4204545;
    public static final int BATTLE_WAITING_SWAP_2 = 4204577;
    public static final int BATTLE_CATCH = 4204817;

    private String fightLabel(NearbyEntity entity) {
        switch ((int) entity.battleState) {
            case BATTLE_PREPARATION:
            case BATTLE_PREPARATION_BOSS:
            case BATTLE_PREPARATION_TIMED:
            case BATTLE_PREPARATION_MULTI:
            case BATTLE_PREPARATION_PVP:
                return getResources().getString(R.string.fight_preparation);
            case BATTLE_FIGHTING:
            case BATTLE_FIGHTING_BOSS:
            case BATTLE_FIGHTING_TIMED:
            case BATTLE_FIGHTING_MULTI:
            case BATTLE_FIGHTING_STORY:
            case BATTLE_FIGHTING_DRAGON:
            case BATTLE_FIGHTING_DRAGON_2:
            case BATTLE_FIGHTING_BAN_SWAP:
                return getResources().getString(R.string.fight_fighting);
            case BATTLE_SUBSTITUTE:
            case BATTLE_SUBSTITUTE_BOSS:
            case BATTLE_SUBSTITUTE_STORY:
                if (entity.fightReverted)
                    return getResources().getString(R.string.fight_leave);
                if (entity.battleOrder == 0)
                    return getResources().getString(R.string.fight_fighting);
                return getResources().getString(R.string.fight_substitute);
            case BATTLE_DIZZINESS:
                return getResources().getString(R.string.fight_dizziness);
            case BATTLE_WAITING_SWAP:
            case BATTLE_WAITING_SWAP_2:
                return getResources().getString(R.string.fight_swap);
            case BATTLE_CATCH:
                return getResources().getString(R.string.fight_catch);
            default:
                return String.valueOf(entity.battleState);
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private String bearingText(int sector) {
        if (sector < 0 || sector >= bearings.length)
            return "";
        return bearings[sector];
    }

    private final class Row {

        private final View root;
        private final int topMarginPx;
        private final TextView name;
        private final TextView level;
        private final LinearLayout badgeGroup;
        private final ArrayList<TextView> badgeChips = new ArrayList<>();
        private final TextView bearing;
        private final TextView distance;
        private final TextView fight;
        private final ImageView gender;
        private final TextView heightLabel;
        private final TextView height;
        private final TextView weightLabel;
        private final TextView weight;
        private final TextView voiceLabel;
        private final TextView voice;
        @Nullable
        private NearbyEntity boundEntity;
        private boolean natureExpanded;
        private String natureIdentity = "";

        Row(View view) {
            root = view;
            topMarginPx = topMarginOf(view);
            name = view.findViewById(R.id.entity_name);
            level = view.findViewById(R.id.entity_level);
            badgeGroup = view.findViewById(R.id.entity_badge);
            bearing = view.findViewById(R.id.entity_bearing);
            distance = view.findViewById(R.id.entity_distance);
            fight = view.findViewById(R.id.entity_fight);
            gender = view.findViewById(R.id.entity_gender);
            heightLabel = view.findViewById(R.id.entity_height_label);
            height = view.findViewById(R.id.entity_height);
            weightLabel = view.findViewById(R.id.entity_weight_label);
            weight = view.findViewById(R.id.entity_weight);
            voiceLabel = view.findViewById(R.id.entity_voice_label);
            voice = view.findViewById(R.id.entity_voice);
            heightLabel.setText(R.string.nearby_height_label);
            weightLabel.setText(R.string.nearby_weight_label);
            voiceLabel.setText(R.string.nearby_voice_label);
        }

        void bind(NearbyEntity entity, double selfX, double selfY, @Nullable Collection<String> alerts) {
            root.setVisibility(VISIBLE);
            boundEntity = entity;
            String identity = entity.identityKey();
            if (!identity.equals(natureIdentity)) {
                natureIdentity = identity;
                natureExpanded = false;
            }
            name.setText(nameText(entity));
            if (entity.level > 0) {
                level.setText(getContext().getString(R.string.nearby_level, entity.level));
                level.setVisibility(VISIBLE);
            } else level.setVisibility(GONE);
            bindBadges(entity, alerts);
            bindGender(entity);
            if (entity.fighting) {
                bearing.setVisibility(GONE);
                distance.setVisibility(GONE);
                fight.setText(fightLabel(entity));
                fight.setVisibility(VISIBLE);
            } else {
                fight.setVisibility(GONE);
                bearing.setVisibility(VISIBLE);
                distance.setVisibility(VISIBLE);
                double dx = entity.worldX - selfX;
                double dy = entity.worldY - selfY;
                bearing.setText(bearingText(NearbyEntityFormat.bearingIndex(dx, dy)));
                distance.setText(NearbyEntityFormat.distance(NearbyEntityFormat.distanceMeters(dx, dy)));
            }
            height.setText(NearbyEntityFormat.height(entity.heightMeters, entity.heightPercentile));
            weight.setText(NearbyEntityFormat.weight(entity.weightKg, entity.weightPercentile));
            voice.setText(NearbyEntityFormat.voice(entity.voice));
            weight.setTextColor(hotColor(entity.weightPercentile >= NearbyEntity.WEIGHT_PERCENTILE_BIG || entity.weightPercentile <= NearbyEntity.WEIGHT_PERCENTILE_SMALL));
            voice.setTextColor(hotColor(entity.voice >= NearbyEntity.VOICE_HIGH || entity.voice <= NearbyEntity.VOICE_LOW));
            if (entity.fighting)
                root.setBackgroundResource(R.drawable.bg_entity_fight);
            else if (!entity.badges.isEmpty())
                root.setBackgroundResource(R.drawable.bg_entity_special);
            else root.setBackgroundResource(R.drawable.bg_entity_normal);
            applyClick();
        }

        void applyTopMargin(boolean flush) {
            ViewGroup.LayoutParams params = root.getLayoutParams();
            if (!(params instanceof LinearLayout.LayoutParams)) return;
            LinearLayout.LayoutParams layoutParams = (LinearLayout.LayoutParams) params;
            int target = flush ? 0 : topMarginPx;
            if (layoutParams.topMargin != target) {
                layoutParams.topMargin = target;
                root.setLayoutParams(layoutParams);
            }
        }

        private void bindBadges(NearbyEntity entity, @Nullable Collection<String> alerts) {
            List<Badge> badges = entity.badges;
            int shown = 0;
            if (badges != null) {
                for (int i = 0; i < badges.size(); i++) {
                    Badge badge = badges.get(i);
                    CharSequence text = badgeLabel(badge);
                    if (text.length() == 0)
                        continue;
                    TextView chip = chipAt(shown);
                    chip.setText(text);
                    applyBadgeBackground(chip, badge);
                    chip.setVisibility(VISIBLE);
                    if (alerts != null) {
                        String alert = NearbyAlertNotification.announceBadge(getContext(), entity, badge);
                        if (alert != null)
                            alerts.add(alert);
                    }
                    shown++;
                }
            }
            for (int i = shown; i < badgeChips.size(); i++)
                badgeChips.get(i).setVisibility(GONE);
            applyChipGaps(shown);
            badgeGroup.setVisibility(shown == 0 ? GONE : VISIBLE);
        }

        private void applyChipGaps(int shown) {
            int gap = dp(CHIP_GAP_DP);
            for (int i = 0; i < badgeChips.size(); i++) {
                TextView chip = badgeChips.get(i);
                ViewGroup.LayoutParams params = chip.getLayoutParams();
                if (!(params instanceof LinearLayout.LayoutParams))
                    continue;
                LinearLayout.LayoutParams layoutParams = (LinearLayout.LayoutParams) params;
                int target = i < shown - 1 ? gap : 0;
                if (layoutParams.rightMargin != target) {
                    layoutParams.rightMargin = target;
                    chip.setLayoutParams(layoutParams);
                }
            }
        }

        private void bindGender(NearbyEntity entity) {
            boolean visible;
            if (entity.gender == NearbyEntity.GENDER_MALE) {
                gender.setImageResource(R.drawable.male);
                visible = true;
            } else if (entity.gender == NearbyEntity.GENDER_FEMALE) {
                gender.setImageResource(R.drawable.female);
                visible = true;
            } else visible = false;
            gender.setVisibility(visible ? VISIBLE : GONE);
            ViewGroup.LayoutParams params = level.getLayoutParams();
            if (params instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) params;
                int target = visible ? dp(4) : dp(6);
                if (lp.leftMargin != target) {
                    lp.leftMargin = target;
                    level.setLayoutParams(lp);
                }
            }
        }

        private CharSequence badgeLabel(Badge badge) {
            switch (badge.kind) {
                case NATURE:
                    return natureLabel(badge.value, natureExpanded);
                case BLOODLINE:
                    return bloodlineLabel(badge.value);
                case PRISMATIC:
                    return getContext().getString(R.string.badge_prismatic);
                case CHROMATIC:
                    return getContext().getString(R.string.badge_chromatic);
                case CHROMATIC_PRISMATIC:
                    return getContext().getString(R.string.badge_chromatic_prismatic);
                case CORRUPTED:
                    return getContext().getString(R.string.badge_corrupted);
                case EXOTIC:
                    return getContext().getString(R.string.badge_exotic);
                case BIG:
                    return getContext().getString(R.string.badge_big);
                case SMALL:
                    return getContext().getString(R.string.badge_small);
                case HIGH:
                    return getContext().getString(R.string.badge_high);
                case LOW:
                    return getContext().getString(R.string.badge_low);
                default:
                    return "";
            }
        }

        private CharSequence bloodlineLabel(int id) {
            String[] names = getResources().getStringArray(R.array.bloodline);
            int index = id - 1;
            if (index < 0 || index >= names.length)
                return "";
            return names[index].trim();
        }

        private CharSequence natureLabel(int id, boolean withEffect) {
            String[] names = getResources().getStringArray(R.array.nature);
            String[] effects = getResources().getStringArray(R.array.nature_effect);
            int index = id - 1;
            if (index < 0 || index >= names.length || index >= effects.length)
                return "";
            String natureName = names[index].trim();
            String effect = effects[index].trim();
            if (!withEffect)
                return natureName;
            if (natureName.length() == 0)
                return effect;
            if (effect.length() == 0)
                return natureName;
            return getContext().getString(R.string.badge_nature_format, natureName, effect);
        }

        private void applyClick() {
            NearbyEntity entity = boundEntity;
            if (entity == null) {
                root.setOnClickListener(null);
                root.setClickable(false);
                return;
            }
            if (entity.fighting) {
                root.setOnClickListener(view -> toggleNature());
                root.setClickable(true);
                return;
            }
            if (entityListener == null) {
                root.setOnClickListener(null);
                root.setClickable(false);
                return;
            }
            root.setOnClickListener(view -> {
                NearbyEntity current = boundEntity;
                OnEntityClickListener target = entityListener;
                if (current != null && target != null)
                    target.onEntityClick(current);
            });
            root.setClickable(true);
        }

        private void toggleNature() {
            NearbyEntity entity = boundEntity;
            if (entity == null) return;
            natureExpanded = !natureExpanded;
            bindBadges(entity, null);
        }

        private void applyBadgeBackground(TextView chip, Badge badge) {
            chip.setBackground(BadgePalette.badgeTint(getContext(), badge));
        }

        private TextView chipAt(int index) {
            while (badgeChips.size() <= index) {
                TextView chip = new TextView(getContext());
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                chip.setLayoutParams(params);
                chip.setBackgroundResource(R.drawable.badge);
                chip.setGravity(Gravity.CENTER);
                chip.setIncludeFontPadding(false);
                chip.setSingleLine(true);
                chip.setTextColor(getContext().getColor(R.color.badge_text));
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, CHIP_TEXT_SP);
                chip.setTypeface(Typeface.DEFAULT_BOLD);
                badgeGroup.addView(chip);
                badgeChips.add(chip);
            }
            return badgeChips.get(index);
        }

        private int hotColor(boolean hot) {
            return getContext().getColor(hot ? R.color.badge : R.color.text);
        }

        private CharSequence nameText(NearbyEntity entity) {
            return trimmed(entity.name);
        }

        private CharSequence trimmed(@Nullable String value) {
            return value == null ? "" : value.trim();
        }
    }
}
