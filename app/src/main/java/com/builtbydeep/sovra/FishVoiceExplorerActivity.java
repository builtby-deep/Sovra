package com.builtbydeep.sovra;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class FishVoiceExplorerActivity extends AppCompatActivity {

    private static final class LanguageSpec {
        final String code;
        final String pillLabel;
        final String menuLabel;

        LanguageSpec(String code, String pillLabel, String menuLabel) {
            this.code = code;
            this.pillLabel = pillLabel;
            this.menuLabel = menuLabel;
        }
    }

    private static final class FilterChipSpec {
        final String id;
        final String label;

        FilterChipSpec(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    private static final Set<String> PRO_TAGS = new HashSet<>(Arrays.asList(
            "professional", "conversational", "narration", "narrative", "clear",
            "crisp", "educational", "documentary", "announcer", "studio", "calm", "measured"
    ));

    private final List<LanguageSpec> languages = new ArrayList<>();
    private final List<FilterChipSpec> trustChips = new ArrayList<>();
    private final List<FilterChipSpec> genderChips = new ArrayList<>();
    private final List<FilterChipSpec> moodChips = new ArrayList<>();

    private String activeLangCode = "hi";
    private String activeTrustId = "official";
    private String activeGenderId = "all";
    private String activeMoodId = "any";
    private boolean favoritesOnly = false;
    private String searchQuery = "";

    private EditText etSearch;
    private ImageView btnClearSearch;
    private TextView btnLanguagePicker;
    private TextView tvCatalogCount;
    private TextView btnFavShortcut;
    private LinearLayout rowTrustChips;
    private LinearLayout rowStyleChips;
    private RecyclerView rvVoices;
    private ProgressBar progressInitial;
    private ProgressBar progressLoadMore;
    private LinearLayout layoutEmpty;
    private TextView tvEmptyMessage;
    private TextView btnResetFilters;

    private final List<FishVoiceStore.FishVoiceItem> displayedItems = new ArrayList<>();
    private VoiceAdapter adapter;

    private int currentPage = 1;
    private boolean hasMorePages = true;
    private boolean isFetching = false;
    private int requestGeneration = 0;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable searchDebounceRunnable;

    private MediaPlayer samplePlayer;
    private String playingVoiceId = "";
    private String loadingVoiceId = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FishVoiceStore.init(this);
        FishRemoteConfig.syncAsync(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_fish_voice_explorer);

        View root = findViewById(R.id.root_explorer);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, insets.top, 0, insets.bottom);
            return windowInsets;
        });

        etSearch = findViewById(R.id.et_search_voices);
        btnClearSearch = findViewById(R.id.btn_clear_search);
        btnLanguagePicker = findViewById(R.id.btn_language_picker);
        tvCatalogCount = findViewById(R.id.tv_catalog_count);
        btnFavShortcut = findViewById(R.id.btn_fav_shortcut);
        rowTrustChips = findViewById(R.id.row_trust_chips);
        rowStyleChips = findViewById(R.id.row_style_chips);
        rvVoices = findViewById(R.id.rv_fish_voices);
        progressInitial = findViewById(R.id.progress_initial);
        progressLoadMore = findViewById(R.id.progress_load_more);
        layoutEmpty = findViewById(R.id.layout_empty_state);
        tvEmptyMessage = findViewById(R.id.tv_empty_message);
        btnResetFilters = findViewById(R.id.btn_reset_filters);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        btnResetFilters.setOnClickListener(v -> resetAllFilters());
        btnLanguagePicker.setOnClickListener(v -> showLanguageMenu());

        btnFavShortcut.setOnClickListener(v -> {
            favoritesOnly = !favoritesOnly;
            renderChipSelection();
            reloadCatalog();
        });

        setupFilterDefinitions();
        updateLanguagePillLabel();
        renderChipSelection();
        updateFavoriteCounter();

        LinearLayoutManager lm = new LinearLayoutManager(this);
        rvVoices.setLayoutManager(lm);
        adapter = new VoiceAdapter();
        rvVoices.setAdapter(adapter);

        rvVoices.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || favoritesOnly || isFetching || !hasMorePages) return;
                int visibleCount = lm.getChildCount();
                int totalCount = lm.getItemCount();
                int firstVisible = lm.findFirstVisibleItemPosition();
                if ((visibleCount + firstVisible) >= totalCount - 5) {
                    loadNextPage();
                }
            }
        });

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                String text = s == null ? "" : s.toString().trim();
                btnClearSearch.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                if (searchDebounceRunnable != null) {
                    mainHandler.removeCallbacks(searchDebounceRunnable);
                }
                searchDebounceRunnable = () -> {
                    if (!text.equals(searchQuery)) {
                        searchQuery = text;
                        reloadCatalog();
                    }
                };
                mainHandler.postDelayed(searchDebounceRunnable, 340);
            }
        });

        btnClearSearch.setOnClickListener(v -> {
            etSearch.setText("");
            searchQuery = "";
            reloadCatalog();
        });

        reloadCatalog();
    }

    private void setupFilterDefinitions() {
        languages.clear();
        languages.add(new LanguageSpec("hi", "🇮🇳 Hindi ▾", "🇮🇳  Hindi (हिन्दी)"));
        languages.add(new LanguageSpec("pa", "🇮🇳 Punjabi ▾", "🇮🇳  Punjabi (ਪੰਜਾਬੀ)"));
        languages.add(new LanguageSpec("en", "🇺🇸 English ▾", "🇺🇸  English (Global)"));
        languages.add(new LanguageSpec("ja", "🇯🇵 Japanese ▾", "🇯🇵  Japanese (日本語)"));
        languages.add(new LanguageSpec("", "🌐 All ▾", "🌐  All Languages (2M+)"));
        languages.add(new LanguageSpec("es", "🇪🇸 Spanish ▾", "🇪🇸  Spanish (Español)"));
        languages.add(new LanguageSpec("ko", "🇰🇷 Korean ▾", "🇰🇷  Korean (한국어)"));
        languages.add(new LanguageSpec("ar", "🇦🇪 Arabic ▾", "🇦🇪  Arabic (العربية)"));

        trustChips.clear();
        trustChips.add(new FilterChipSpec("official", "Fish Official 🛡️"));
        trustChips.add(new FilterChipSpec("safe", "Safe to use ✅"));
        trustChips.add(new FilterChipSpec("pro", "Professional 🎙️"));
        trustChips.add(new FilterChipSpec("all", "All Voices 🌐"));
        trustChips.add(new FilterChipSpec("my_voices", "My Voices 👤"));

        genderChips.clear();
        genderChips.add(new FilterChipSpec("all", "All"));
        genderChips.add(new FilterChipSpec("female", "Female ♀"));
        genderChips.add(new FilterChipSpec("male", "Male ♂"));

        moodChips.clear();
        moodChips.add(new FilterChipSpec("narration", "Narration"));
        moodChips.add(new FilterChipSpec("conversational", "Conversational"));
        moodChips.add(new FilterChipSpec("deep", "Deep"));
        moodChips.add(new FilterChipSpec("dramatic", "Dramatic"));
        moodChips.add(new FilterChipSpec("social-media", "Social Media"));
        moodChips.add(new FilterChipSpec("educational", "Educational"));
        moodChips.add(new FilterChipSpec("character", "Character"));
    }

    private void resetAllFilters() {
        etSearch.setText("");
        searchQuery = "";
        favoritesOnly = false;
        activeGenderId = "all";
        activeMoodId = "any";
        if ("pa".equals(activeLangCode) && "official".equals(activeTrustId)) {
            activeTrustId = "all";
        }
        renderChipSelection();
        reloadCatalog();
    }

    private void updateLanguagePillLabel() {
        for (LanguageSpec spec : languages) {
            if (spec.code.equals(activeLangCode)) {
                btnLanguagePicker.setText(spec.pillLabel);
                return;
            }
        }
        btnLanguagePicker.setText("🌐 All ▾");
    }

    private void showLanguageMenu() {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundResource(R.drawable.bg_dropdown_menu);
        int pad = (int) (8 * density);
        container.setPadding(pad, pad, pad, pad);

        PopupWindow popup = new PopupWindow(
                container,
                (int) (210 * density),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                true
        );
        popup.setElevation(16 * density);

        for (LanguageSpec spec : languages) {
            TextView item = new TextView(this);
            boolean isSelected = spec.code.equals(activeLangCode);
            item.setText(spec.menuLabel);
            item.setTextSize(13.5f);
            item.setTextColor(isSelected ? Color.parseColor("#00E5FF") : Color.parseColor("#E2E8F0"));
            if (isSelected) {
                item.setBackgroundResource(R.drawable.bg_fish_chip);
                item.setSelected(true);
            }
            int hPad = (int) (12 * density);
            int vPad = (int) (10 * density);
            item.setPadding(hPad, vPad, hPad, vPad);
            item.setOnClickListener(v -> {
                popup.dismiss();
                if (!spec.code.equals(activeLangCode)) {
                    activeLangCode = spec.code;
                    favoritesOnly = false;
                    // Fish Official currently has 0 Punjabi models; auto-switch to All Voices for smooth UX
                    if ("pa".equals(activeLangCode) && "official".equals(activeTrustId)) {
                        activeTrustId = "all";
                        Toast.makeText(this, "Showing all Punjabi voices", Toast.LENGTH_SHORT).show();
                    }
                    updateLanguagePillLabel();
                    renderChipSelection();
                    reloadCatalog();
                }
            });
            container.addView(item);
        }

        popup.showAsDropDown(btnLanguagePicker, (int) (-90 * density), (int) (6 * density));
    }

    private void renderChipSelection() {
        float density = getResources().getDisplayMetrics().density;

        rowTrustChips.removeAllViews();
        for (FilterChipSpec chip : trustChips) {
            boolean selected = !favoritesOnly && chip.id.equals(activeTrustId);
            TextView tv = buildChipView(chip.label, selected);
            tv.setOnClickListener(v -> {
                favoritesOnly = false;
                activeTrustId = chip.id;
                renderChipSelection();
                reloadCatalog();
            });
            rowTrustChips.addView(tv);
        }

        rowStyleChips.removeAllViews();
        for (FilterChipSpec chip : genderChips) {
            boolean selected = !favoritesOnly && chip.id.equals(activeGenderId);
            TextView tv = buildChipView(chip.label, selected);
            tv.setOnClickListener(v -> {
                favoritesOnly = false;
                activeGenderId = chip.id;
                renderChipSelection();
                reloadCatalog();
            });
            rowStyleChips.addView(tv);
        }

        View divider = new View(this);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                (int) (1 * density),
                (int) (20 * density)
        );
        divLp.setMargins((int) (2 * density), (int) (6 * density), (int) (10 * density), (int) (6 * density));
        divider.setLayoutParams(divLp);
        divider.setBackgroundColor(Color.parseColor("#1E293B"));
        rowStyleChips.addView(divider);

        for (FilterChipSpec chip : moodChips) {
            boolean selected = !favoritesOnly && chip.id.equals(activeMoodId);
            TextView tv = buildChipView(chip.label, selected);
            tv.setOnClickListener(v -> {
                favoritesOnly = false;
                activeMoodId = chip.id.equals(activeMoodId) ? "any" : chip.id;
                renderChipSelection();
                reloadCatalog();
            });
            rowStyleChips.addView(tv);
        }

        btnFavShortcut.setSelected(favoritesOnly);
    }

    private TextView buildChipView(String label, boolean selected) {
        float density = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12f);
        tv.setTextColor(selected ? Color.parseColor("#00E5FF") : Color.parseColor("#CBD5E1"));
        tv.setBackgroundResource(R.drawable.bg_fish_chip);
        tv.setSelected(selected);
        int padH = (int) (12 * density);
        int padV = (int) (6.5f * density);
        tv.setPadding(padH, padV, padH, padV);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd((int) (8 * density));
        tv.setLayoutParams(lp);
        return tv;
    }

    private void updateFavoriteCounter() {
        int count = FishVoiceStore.getFavorites(this).size();
        btnFavShortcut.setText("⭐ " + count);
    }

    private void reloadCatalog() {
        requestGeneration++;
        currentPage = 1;
        hasMorePages = true;
        isFetching = false;
        displayedItems.clear();
        adapter.notifyDataSetChanged();
        layoutEmpty.setVisibility(View.GONE);

        if (favoritesOnly) {
            progressInitial.setVisibility(View.GONE);
            progressLoadMore.setVisibility(View.GONE);
            List<FishVoiceStore.FishVoiceItem> favs = FishVoiceStore.getFavorites(this);
            String q = searchQuery.toLowerCase(Locale.ROOT);
            for (FishVoiceStore.FishVoiceItem item : favs) {
                if (q.isEmpty()
                        || item.title.toLowerCase(Locale.ROOT).contains(q)
                        || item.region.toLowerCase(Locale.ROOT).contains(q)) {
                    displayedItems.add(item);
                }
            }
            adapter.notifyDataSetChanged();
            tvCatalogCount.setText(favs.size() + " Starred • Home Dropdown Synced");
            if (displayedItems.isEmpty()) {
                layoutEmpty.setVisibility(View.VISIBLE);
                tvEmptyMessage.setText(favs.isEmpty()
                        ? "No starred voices yet.\nTap ⭐ on any speaker to pin it to Home!"
                        : "No starred voices match \"" + searchQuery + "\"");
            }
            return;
        }

        progressInitial.setVisibility(View.VISIBLE);
        loadNextPage();
    }

    private void loadNextPage() {
        if (isFetching || !hasMorePages) return;
        isFetching = true;
        final int gen = requestGeneration;
        final int targetPage = currentPage;
        final String lang = activeLangCode;
        final String trust = activeTrustId;
        final String gender = activeGenderId;
        final String mood = activeMoodId;
        final String query = searchQuery;

        if (targetPage > 1) {
            progressLoadMore.setVisibility(View.VISIBLE);
        }

        final boolean licensedOnly = "safe".equals(trust);
        final boolean selfOnly = "my_voices".equals(trust);
        final String authorId = "official".equals(trust) ? FishVoiceStore.FISH_OFFICIAL_AUTHOR_ID : "";
        final String sortBy = selfOnly ? "created_at" : "task_count";
        final boolean needsClientFilter = !"all".equals(gender) || !"any".equals(mood) || "pro".equals(trust);

        new Thread(() -> {
            try {
                ArrayList<FishVoiceStore.FishVoiceItem> batchMatches = new ArrayList<>();
                int pageCursor = targetPage;
                int totalServer = 0;
                boolean serverHasMore = false;
                int attempts = 0;
                int maxAttempts = needsClientFilter ? 4 : 1;

                while (attempts < maxAttempts) {
                    attempts++;
                    FishVoiceStore.SearchPage page = FishVoiceStore.fetchLiveModels(
                            getApplicationContext(),
                            query,
                            sortBy,
                            lang,
                            "",
                            licensedOnly,
                            selfOnly,
                            authorId,
                            pageCursor,
                            40
                    );
                    totalServer = page.total;
                    serverHasMore = page.hasMore;
                    pageCursor++;

                    for (FishVoiceStore.FishVoiceItem item : page.items) {
                        if (matchesClientFilters(item, trust, gender, mood)) {
                            batchMatches.add(item);
                        }
                    }
                    if (!serverHasMore || batchMatches.size() >= 15 || !needsClientFilter) {
                        break;
                    }
                }

                final int nextPage = pageCursor;
                final int finalTotal = totalServer;
                final boolean finalHasMore = serverHasMore;

                mainHandler.post(() -> {
                    if (gen != requestGeneration || isFinishing()) return;
                    isFetching = false;
                    progressInitial.setVisibility(View.GONE);
                    progressLoadMore.setVisibility(View.GONE);
                    currentPage = nextPage;
                    hasMorePages = finalHasMore;

                    int insertStart = displayedItems.size();
                    for (FishVoiceStore.FishVoiceItem candidate : batchMatches) {
                        boolean exists = false;
                        for (FishVoiceStore.FishVoiceItem existing : displayedItems) {
                            if (existing.id.equals(candidate.id)) {
                                exists = true;
                                break;
                            }
                        }
                        if (!exists) displayedItems.add(candidate);
                    }
                    if (displayedItems.size() > insertStart) {
                        adapter.notifyItemRangeInserted(insertStart, displayedItems.size() - insertStart);
                    }

                    String countLabel = needsClientFilter
                            ? (displayedItems.size() + " Matched")
                            : String.format(Locale.US, "%,d Voices", finalTotal);
                    tvCatalogCount.setText(countLabel + " • " + FishRemoteConfig.getActiveModel());

                    if (displayedItems.isEmpty()) {
                        layoutEmpty.setVisibility(View.VISIBLE);
                        tvEmptyMessage.setText("No speakers matched these filters.\nTap Reset Filters or switch language/tab.");
                    } else {
                        layoutEmpty.setVisibility(View.GONE);
                    }
                });
            } catch (Exception error) {
                mainHandler.post(() -> {
                    if (gen != requestGeneration || isFinishing()) return;
                    isFetching = false;
                    progressInitial.setVisibility(View.GONE);
                    progressLoadMore.setVisibility(View.GONE);

                    if (displayedItems.isEmpty()) {
                        displayedItems.addAll(FishVoiceStore.getOfflineFallbackCatalog());
                        adapter.notifyDataSetChanged();
                        tvCatalogCount.setText("Offline Studio Pack • Check Internet");
                        Toast.makeText(this, "Live sync failed: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "fish-voice-explorer-fetch").start();
    }

    private boolean matchesClientFilters(FishVoiceStore.FishVoiceItem item, String trust, String gender, String mood) {
        if ("female".equals(gender) && !"Female".equalsIgnoreCase(item.gender)) return false;
        if ("male".equals(gender) && !"Male".equalsIgnoreCase(item.gender)) return false;

        if ("pro".equals(trust)) {
            boolean isPro = item.isOfficial || item.isLicensed;
            if (!isPro) {
                for (String t : item.tags) {
                    if (PRO_TAGS.contains(t.toLowerCase(Locale.ROOT))) {
                        isPro = true;
                        break;
                    }
                }
            }
            if (!isPro) return false;
        }

        if (!"any".equals(mood)) {
            boolean hasMood = false;
            String needle = mood.toLowerCase(Locale.ROOT);
            for (String t : item.tags) {
                String lower = t.toLowerCase(Locale.ROOT);
                if (lower.contains(needle) || ("character".equals(needle) && lower.contains("character"))) {
                    hasMood = true;
                    break;
                }
            }
            if (!hasMood) return false;
        }
        return true;
    }

    // --- Sample Audio Preview Playback ---

    private void updatePlaybackItemVisuals(String prevPlaying, String prevLoading) {
        if (adapter == null) return;
        for (int i = 0; i < displayedItems.size(); i++) {
            String id = displayedItems.get(i).id;
            if (id.equals(prevPlaying) || id.equals(prevLoading)
                    || id.equals(playingVoiceId) || id.equals(loadingVoiceId)) {
                adapter.notifyItemChanged(i);
            }
        }
    }

    private void toggleSamplePlayback(FishVoiceStore.FishVoiceItem item) {
        if (item == null) return;
        if (item.id.equals(playingVoiceId) || item.id.equals(loadingVoiceId)) {
            stopSamplePlayback();
            return;
        }
        stopSamplePlayback();

        if (!TextUtils.isEmpty(item.sampleUrl)) {
            playUrlStream(item.id, item.sampleUrl);
            return;
        }

        SharedPreferences sp = getSharedPreferences("sp1", MODE_PRIVATE);
        String apiKey = sp.getString(CloudTtsClients.getApiKeyPreference(CloudTtsClients.FISH), "").trim();
        if (apiKey.isEmpty()) {
            Toast.makeText(this, "Add Fish API key to preview voices without sample URL", Toast.LENGTH_SHORT).show();
            return;
        }
        String prevPlaying = playingVoiceId;
        String prevLoading = loadingVoiceId;
        loadingVoiceId = item.id;
        updatePlaybackItemVisuals(prevPlaying, prevLoading);

        new Thread(() -> {
            try {
                CloudTtsProvider provider = CloudTtsClients.get(CloudTtsClients.FISH);
                String previewText = item.locale.startsWith("hi")
                        ? "नमस्ते, यह सवरा स्टूडियो की आवाज़ है।"
                        : item.locale.startsWith("pa")
                        ? "ਸਤ ਸ੍ਰੀ ਅਕਾਲ, ਇਹ ਸਵਰਾ ਸਟੂਡੀਓ ਦੀ ਆਵਾਜ਼ ਹੈ।"
                        : "Hello there, this is Sovra studio voice.";
                String previewLang = item.locale.startsWith("hi") ? "hi" : item.locale.startsWith("pa") ? "pa" : "en";
                byte[] wav = provider.synthesize(
                        apiKey,
                        FishRemoteConfig.getActiveModel(),
                        item.toCloudVoice(),
                        previewText,
                        previewLang,
                        1.0f,
                        1.0f,
                        true
                );
                File tmp = File.createTempFile("fish-preview-", ".wav", getCacheDir());
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(wav);
                }
                mainHandler.post(() -> {
                    if (!item.id.equals(loadingVoiceId) || isFinishing()) {
                        tmp.delete();
                        return;
                    }
                    playLocalFile(item.id, tmp);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (item.id.equals(loadingVoiceId)) {
                        String oldL = loadingVoiceId;
                        loadingVoiceId = "";
                        updatePlaybackItemVisuals(playingVoiceId, oldL);
                    }
                    Toast.makeText(this, "Preview unavailable", Toast.LENGTH_SHORT).show();
                });
            }
        }, "fish-sample-synth").start();
    }

    private void playUrlStream(String voiceId, String url) {
        try {
            String prevPlaying = playingVoiceId;
            String prevLoading = loadingVoiceId;
            loadingVoiceId = voiceId;
            updatePlaybackItemVisuals(prevPlaying, prevLoading);

            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(url);
            mp.setOnPreparedListener(player -> {
                if (!voiceId.equals(loadingVoiceId) || isFinishing()) {
                    player.release();
                    return;
                }
                String oldP = playingVoiceId;
                String oldL = loadingVoiceId;
                loadingVoiceId = "";
                playingVoiceId = voiceId;
                updatePlaybackItemVisuals(oldP, oldL);
                player.start();
            });
            mp.setOnCompletionListener(player -> stopSamplePlayback());
            mp.setOnErrorListener((player, what, extra) -> {
                stopSamplePlayback();
                Toast.makeText(this, "Unable to play sample audio", Toast.LENGTH_SHORT).show();
                return true;
            });
            samplePlayer = mp;
            mp.prepareAsync();
        } catch (Exception e) {
            stopSamplePlayback();
            Toast.makeText(this, "Sample audio error", Toast.LENGTH_SHORT).show();
        }
    }

    private void playLocalFile(String voiceId, File file) {
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.setOnPreparedListener(player -> {
                String oldP = playingVoiceId;
                String oldL = loadingVoiceId;
                loadingVoiceId = "";
                playingVoiceId = voiceId;
                updatePlaybackItemVisuals(oldP, oldL);
                player.start();
            });
            mp.setOnCompletionListener(player -> {
                file.delete();
                stopSamplePlayback();
            });
            mp.setOnErrorListener((player, what, extra) -> {
                file.delete();
                stopSamplePlayback();
                return true;
            });
            samplePlayer = mp;
            mp.prepareAsync();
        } catch (Exception e) {
            file.delete();
            stopSamplePlayback();
        }
    }

    private void stopSamplePlayback() {
        String prevPlaying = playingVoiceId;
        String prevLoading = loadingVoiceId;
        loadingVoiceId = "";
        playingVoiceId = "";
        if (samplePlayer != null) {
            try {
                if (samplePlayer.isPlaying()) samplePlayer.stop();
            } catch (Exception ignored) {}
            try {
                samplePlayer.release();
            } catch (Exception ignored) {}
            samplePlayer = null;
        }
        updatePlaybackItemVisuals(prevPlaying, prevLoading);
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopSamplePlayback();
    }

    @Override
    protected void onDestroy() {
        stopSamplePlayback();
        super.onDestroy();
    }

    // --- RecyclerView Adapter ---

    private final class VoiceAdapter extends RecyclerView.Adapter<VoiceAdapter.Holder> {

        final class Holder extends RecyclerView.ViewHolder {
            final View btnPreviewAvatar;
            final ImageView ivAvatar;
            final ImageView ivPlayState;
            final TextView tvTitle;
            final TextView tvTrustBadge;
            final TextView tvFlag;
            final TextView tvMeta;
            final LinearLayout layoutTags;
            final TextView tvTag1;
            final TextView tvTag2;
            final TextView tvTag3;
            final ImageView btnStar;
            final TextView btnUse;

            Holder(@NonNull View v) {
                super(v);
                btnPreviewAvatar = v.findViewById(R.id.btn_preview_avatar);
                ivAvatar = v.findViewById(R.id.iv_gender_avatar);
                ivPlayState = v.findViewById(R.id.iv_play_state);
                tvTitle = v.findViewById(R.id.tv_voice_title);
                tvTrustBadge = v.findViewById(R.id.tv_trust_badge);
                tvFlag = v.findViewById(R.id.tv_voice_flag);
                tvMeta = v.findViewById(R.id.tv_voice_meta);
                layoutTags = v.findViewById(R.id.layout_tags);
                tvTag1 = v.findViewById(R.id.tv_tag_1);
                tvTag2 = v.findViewById(R.id.tv_tag_2);
                tvTag3 = v.findViewById(R.id.tv_tag_3);
                btnStar = v.findViewById(R.id.btn_star_favorite);
                btnUse = v.findViewById(R.id.btn_use_voice_item);
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_fish_voice, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            FishVoiceStore.FishVoiceItem item = displayedItems.get(position);
            boolean isFemale = "Female".equalsIgnoreCase(item.gender);
            h.ivAvatar.setImageResource(isFemale ? R.drawable.ic_female_avatar : R.drawable.ic_male_avatar);

            boolean isPlaying = item.id.equals(playingVoiceId);
            boolean isBuffering = item.id.equals(loadingVoiceId);
            h.ivPlayState.setImageResource((isPlaying || isBuffering)
                    ? R.drawable.icon_pause_circle
                    : R.drawable.icon_play_circle);
            h.ivPlayState.setColorFilter(Color.parseColor(isPlaying ? "#00E5FF" : "#38BDF8"));

            h.tvTitle.setText(item.title);
            h.tvFlag.setText(item.flag);

            if (item.isOfficial) {
                h.tvTrustBadge.setVisibility(View.VISIBLE);
                h.tvTrustBadge.setText("OFFICIAL");
                h.tvTrustBadge.setTextColor(Color.parseColor("#00E5FF"));
                h.tvTrustBadge.setBackgroundResource(R.drawable.bg_badge_official);
            } else if (item.isLicensed) {
                h.tvTrustBadge.setVisibility(View.VISIBLE);
                h.tvTrustBadge.setText("SAFE");
                h.tvTrustBadge.setTextColor(Color.parseColor("#10B981"));
                h.tvTrustBadge.setBackgroundResource(R.drawable.bg_badge_safe);
            } else {
                h.tvTrustBadge.setVisibility(View.GONE);
            }

            String likes = item.likeCount > 0 ? (" • ♥ " + item.likeCount) : "";
            h.tvMeta.setText(FishRemoteConfig.getActiveModel() + " • " + item.formattedUses() + likes);

            List<String> cleanTags = new ArrayList<>();
            for (String t : item.tags) {
                String lower = t.toLowerCase(Locale.ROOT);
                if (!lower.equals("female") && !lower.equals("male")
                        && !lower.equals("hindi") && !lower.equals("hi-in")
                        && !lower.equals("english") && !lower.equals("en-us")
                        && !t.isEmpty()) {
                    cleanTags.add(t);
                    if (cleanTags.size() == 3) break;
                }
            }

            h.layoutTags.setVisibility(View.VISIBLE);
            if (cleanTags.isEmpty()) {
                h.tvTag1.setVisibility(View.VISIBLE);
                h.tvTag1.setText(item.region);
                h.tvTag2.setVisibility(View.GONE);
                h.tvTag3.setVisibility(View.GONE);
            } else {
                h.tvTag1.setVisibility(View.VISIBLE);
                h.tvTag1.setText(cleanTags.get(0));
                if (cleanTags.size() > 1) {
                    h.tvTag2.setVisibility(View.VISIBLE);
                    h.tvTag2.setText(cleanTags.get(1));
                } else {
                    h.tvTag2.setVisibility(View.GONE);
                }
                if (cleanTags.size() > 2) {
                    h.tvTag3.setVisibility(View.VISIBLE);
                    h.tvTag3.setText(cleanTags.get(2));
                } else {
                    h.tvTag3.setVisibility(View.GONE);
                }
            }

            boolean starred = FishVoiceStore.isFavorite(FishVoiceExplorerActivity.this, item.id);
            h.btnStar.setImageResource(starred ? R.drawable.icon_favorite : R.drawable.icon_favorite_outline);
            h.btnStar.setColorFilter(Color.parseColor(starred ? "#FBBF24" : "#64748B"));

            h.btnPreviewAvatar.setOnClickListener(v -> toggleSamplePlayback(item));

            h.btnStar.setOnClickListener(v -> {
                int pos = h.getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                FishVoiceStore.FishVoiceItem target = displayedItems.get(pos);
                boolean nowStarred = FishVoiceStore.toggleFavorite(FishVoiceExplorerActivity.this, target);
                updateFavoriteCounter();
                if (favoritesOnly && !nowStarred) {
                    displayedItems.remove(pos);
                    notifyItemRemoved(pos);
                    tvCatalogCount.setText(displayedItems.size() + " Starred • Home Dropdown Synced");
                    if (displayedItems.isEmpty()) {
                        layoutEmpty.setVisibility(View.VISIBLE);
                        tvEmptyMessage.setText("No starred voices yet.\nTap ⭐ on any speaker to pin it to Home!");
                    }
                } else {
                    notifyItemChanged(pos);
                }
                Toast.makeText(
                        FishVoiceExplorerActivity.this,
                        nowStarred ? "⭐ Added to Home Screen Dropdown" : "Removed from Favorites",
                        Toast.LENGTH_SHORT
                ).show();
            });

            h.btnUse.setOnClickListener(v -> {
                stopSamplePlayback();
                FishVoiceStore.useVoiceForHome(FishVoiceExplorerActivity.this, item);
                finish();
            });
        }

        @Override
        public int getItemCount() {
            return displayedItems.size();
        }
    }
}
