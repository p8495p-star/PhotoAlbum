package ru.photoframe.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Full-screen, D-pad-friendly local media manager for the TV. */
final class TvGalleryDialog {
    private final Activity activity;
    private final ExoPlayer sharedVideoPlayer;
    private final PlayerView slideshowPlayerView;
    // Thumbnail extraction is serialized and suspended during full-screen video playback.
    private ExecutorService background = Executors.newSingleThreadExecutor();
    private FrameLayout previewOverlay;
    private ViewGroup previewRoot;
    private View mainControlPanel;
    private int previousControlPanelVisibility = View.VISIBLE;
    private int previewPlayerVisibility = View.GONE;
    private float previewPreviousVolume = 0f;
    private boolean galleryHiddenForPreview = false;
    private List<GalleryItem> previewItems = new ArrayList<>();
    private int previewIndex = -1;
    private final List<GalleryItem> photos = new ArrayList<>();
    private final List<GalleryItem> videos = new ArrayList<>();

    private Dialog dialog;
    private GalleryAdapter adapter;
    private GridView grid;
    private TextView emptyView;
    private Button photosTab;
    private Button videosTab;
    private Button selectAllButton;
    private Button previewButton;
    private Button deleteButton;
    private Button footerCloseButton;
    private String currentKind = "photo";
    private List<GalleryItem> visibleItems = photos;
    private GalleryItem focusedItem;
    private long centerKeyDownAt;
    private boolean centerKeyLongPressHandled;

    private static final class GalleryItem {
        final File file;
        final boolean video;
        Bitmap thumbnail;
        boolean loading;
        boolean selected;
        boolean focused;

        GalleryItem(File file, boolean video) {
            this.file = file;
            this.video = video;
        }
    }

    TvGalleryDialog(Activity activity, ExoPlayer sharedVideoPlayer,
                    PlayerView slideshowPlayerView, View mainControlPanel) {
        this.activity = activity;
        this.sharedVideoPlayer = sharedVideoPlayer;
        this.slideshowPlayerView = slideshowPlayerView;
        this.mainControlPanel = mainControlPanel;
        loadItems("photo", photos);
        loadItems("video", videos);
    }

    void show() {
        dialog = new Dialog(activity);
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(28), dp(18), dp(28), dp(18));
        page.setBackgroundColor(0xFF0B1220);
        page.setFocusableInTouchMode(true);

        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText("Галерея");
        title.setTextSize(22);
        title.setTypeface(null, 1);
        title.setTextColor(0xFFF4F7FC);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        selectAllButton = button("Выбрать все");
        selectAllButton.setId(View.generateViewId());
        header.addView(selectAllButton, new LinearLayout.LayoutParams(dp(180), dp(46)));
        Button closeButton = button("Закрыть");
        closeButton.setId(View.generateViewId());
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(dp(150), dp(46));
        closeParams.leftMargin = dp(8);
        header.addView(closeButton, closeParams);
        page.addView(header);

        LinearLayout tabs = new LinearLayout(activity);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        tabs.setPadding(0, dp(12), 0, dp(10));
        photosTab = button("Фото (" + photos.size() + ")");
        photosTab.setId(View.generateViewId());
        videosTab = button("Видео (" + videos.size() + ")");
        videosTab.setId(View.generateViewId());
        photosTab.setOnFocusChangeListener((v, focused) ->
                applyTabStyle(photosTab, "photo".equals(currentKind), focused));
        videosTab.setOnFocusChangeListener((v, focused) ->
                applyTabStyle(videosTab, "video".equals(currentKind), focused));
        LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        tabParams.setMargins(0, 0, dp(8), 0);
        tabs.addView(photosTab, tabParams);
        LinearLayout.LayoutParams videoTabParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        videoTabParams.setMargins(dp(8), 0, 0, 0);
        tabs.addView(videosTab, videoTabParams);
        page.addView(tabs);

        FrameLayout content = new FrameLayout(activity);
        grid = new GridView(activity);
        grid.setId(View.generateViewId());
        grid.setFocusable(true);
        grid.setFocusableInTouchMode(true);
        grid.setNumColumns(5);
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(12));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setClipToPadding(false);
        grid.setPadding(dp(4), dp(8), dp(4), dp(8));
        content.addView(grid, new FrameLayout.LayoutParams(-1, -1));

        emptyView = new TextView(activity);
        emptyView.setTextColor(0xFFB7C4D5);
        emptyView.setId(View.generateViewId());
        emptyView.setTextSize(19);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setFocusable(true);
        emptyView.setFocusableInTouchMode(true);
        emptyView.setPadding(dp(20), dp(12), dp(20), dp(12));
        emptyView.setOnFocusChangeListener((v, focused) -> {
            emptyView.setBackgroundColor(focused ? 0xFF263B54 : Color.TRANSPARENT);
            emptyView.setTextColor(focused ? Color.WHITE : 0xFFB7C4D5);
        });
        content.addView(emptyView, new FrameLayout.LayoutParams(-1, -1));
        grid.setEmptyView(emptyView);
        page.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout footer = new LinearLayout(activity);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(0, dp(12), 0, 0);
        previewButton = button("Просмотреть");
        previewButton.setId(View.generateViewId());
        deleteButton = button("Удалить (0)");
        deleteButton.setId(View.generateViewId());
        footerCloseButton = button("Назад");
        footerCloseButton.setId(View.generateViewId());
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(0, dp(52), 1f);
        footerParams.setMargins(0, 0, dp(8), 0);
        footer.addView(previewButton, footerParams);
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(0, dp(52), 1f);
        deleteParams.setMargins(dp(4), 0, dp(4), 0);
        footer.addView(deleteButton, deleteParams);
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(0, dp(52), 1f);
        backParams.setMargins(dp(8), 0, 0, 0);
        footer.addView(footerCloseButton, backParams);
        page.addView(footer);

        adapter = new GalleryAdapter(visibleItems);
        grid.setAdapter(adapter);

        photosTab.setOnClickListener(v -> {
            switchKind("photo");
            requestMediaAreaFocus();
        });
        videosTab.setOnClickListener(v -> {
            switchKind("video");
            requestMediaAreaFocus();
        });
        selectAllButton.setOnClickListener(v -> toggleSelectAll());
        previewButton.setOnClickListener(v -> previewSelected());
        deleteButton.setOnClickListener(v -> confirmDeleteSelected());
        closeButton.setOnClickListener(v -> dialog.dismiss());
        footerCloseButton.setOnClickListener(v -> dialog.dismiss());

        // Make the D-pad path deterministic instead of relying on Android's spatial guess.
        selectAllButton.setNextFocusDownId(photosTab.getId());
        selectAllButton.setNextFocusRightId(closeButton.getId());
        closeButton.setNextFocusLeftId(selectAllButton.getId());
        closeButton.setNextFocusDownId(videosTab.getId());
        photosTab.setNextFocusRightId(videosTab.getId());
        videosTab.setNextFocusLeftId(photosTab.getId());
        photosTab.setNextFocusUpId(selectAllButton.getId());
        videosTab.setNextFocusUpId(closeButton.getId());
        photosTab.setNextFocusDownId(grid.getId());
        videosTab.setNextFocusDownId(grid.getId());
        grid.setNextFocusUpId(photosTab.getId());
        grid.setNextFocusDownId(previewButton.getId());
        previewButton.setNextFocusUpId(grid.getId());
        previewButton.setNextFocusRightId(deleteButton.getId());
        deleteButton.setNextFocusLeftId(previewButton.getId());
        deleteButton.setNextFocusRightId(footerCloseButton.getId());
        footerCloseButton.setNextFocusLeftId(deleteButton.getId());
        footerCloseButton.setNextFocusUpId(grid.getId());
        emptyView.setNextFocusUpId(photosTab.getId());
        emptyView.setNextFocusDownId(footerCloseButton.getId());
        emptyView.setNextFocusLeftId(photosTab.getId());
        emptyView.setNextFocusRightId(videosTab.getId());

        // Short OK/click opens the selected media. Selection is reserved for a long press.
        // Short touch/OK opens media; a touch long-press toggles selection.
        grid.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= visibleItems.size()) return;
            GalleryItem item = visibleItems.get(position);
            setFocusedItem(item, view);
            showPreview(item);
        });
        grid.setLongClickable(true);
        grid.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= visibleItems.size()) return true;
            toggleItemSelection(position, view);
            return true;
        });

        // Consume DOWN and UP for remote OK. Android's default item click/long-click
        // is bypassed, preventing the same held key from changing selection twice.
        grid.setOnKeyListener((view, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    && keyCode != android.view.KeyEvent.KEYCODE_ENTER
                    && keyCode != android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) {
                return false;
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) {
                    centerKeyDownAt = event.getDownTime();
                    centerKeyLongPressHandled = false;
                } else {
                    centerKeyLongPressHandled = true;
                }
                return true;
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                boolean longPress = centerKeyLongPressHandled
                        || (centerKeyDownAt > 0L
                        && event.getEventTime() - centerKeyDownAt >= 600L);
                centerKeyDownAt = 0L;
                centerKeyLongPressHandled = false;
                int position = grid.getSelectedItemPosition();
                if (position >= 0 && position < visibleItems.size()) {
                    View itemView = grid.getChildAt(position - grid.getFirstVisiblePosition());
                    if (longPress) {
                        toggleItemSelection(position, itemView);
                    } else {
                        GalleryItem item = visibleItems.get(position);
                        setFocusedItem(item, itemView);
                        showPreview(item);
                    }
                }
                return true;
            }
            return true;
        });

        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= visibleItems.size()) return;
                GalleryItem next = visibleItems.get(position);
                if (focusedItem != null && focusedItem != next) {
                    GalleryItem previous = focusedItem;
                    previous.focused = false;
                    int oldPosition = visibleItems.indexOf(previous);
                    int firstVisible = grid.getFirstVisiblePosition();
                    if (oldPosition >= firstVisible
                            && oldPosition < firstVisible + grid.getChildCount()) {
                        View oldView = grid.getChildAt(oldPosition - firstVisible);
                        if (oldView != null) oldView.setBackground(itemBackground(previous.selected, false));
                    }
                }
                focusedItem = next;
                next.focused = true;
                if (view != null) view.setBackground(itemBackground(next.selected, true));
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {
                if (focusedItem != null) {
                    GalleryItem previous = focusedItem;
                    previous.focused = false;
                    int oldPosition = visibleItems.indexOf(previous);
                    int firstVisible = grid.getFirstVisiblePosition();
                    if (oldPosition >= firstVisible
                            && oldPosition < firstVisible + grid.getChildCount()) {
                        View oldView = grid.getChildAt(oldPosition - firstVisible);
                        if (oldView != null) oldView.setBackground(itemBackground(previous.selected, false));
                    }
                    focusedItem = null;
                }
            }
        });

        dialog.setContentView(page);
        dialog.setOnDismissListener(d -> {
            if (background != null) background.shutdownNow();
            background = null;
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        switchKind("photo");
        photosTab.requestFocus();
    }

    private void loadItems(String kind, List<GalleryItem> destination) {
        File folder = new File(new File(activity.getFilesDir(), "media"), kind);
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isFile() && isSupported(file, kind)) {
                destination.add(new GalleryItem(file, "video".equals(kind)));
            }
        }
        destination.sort((a, b) -> Long.compare(b.file.lastModified(), a.file.lastModified()));
    }

    private boolean isSupported(File file, String kind) {
        String name = file.getName().toLowerCase(java.util.Locale.ROOT);
        if ("photo".equals(kind)) {
            return name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")
                    || name.endsWith(".webp") || name.endsWith(".bmp") || name.endsWith(".gif");
        }
        return name.endsWith(".mp4") || name.endsWith(".m4v") || name.endsWith(".mkv")
                || name.endsWith(".webm") || name.endsWith(".mov") || name.endsWith(".3gp");
    }

    private void switchKind(String kind) {
        if (focusedItem != null) focusedItem.focused = false;
        focusedItem = null;
        currentKind = kind;
        visibleItems = "video".equals(kind) ? videos : photos;
        if (adapter != null) adapter.setItems(visibleItems);
        if (grid != null && !visibleItems.isEmpty()) grid.setSelection(0);

        boolean showPhotos = "photo".equals(kind);
        if (photosTab != null && videosTab != null) {
            applyTabStyle(photosTab, showPhotos, photosTab.isFocused());
            applyTabStyle(videosTab, !showPhotos, videosTab.isFocused());
            int contentTarget = visibleItems.isEmpty() ? emptyView.getId() : grid.getId();
            photosTab.setNextFocusDownId(contentTarget);
            videosTab.setNextFocusDownId(contentTarget);
            grid.setNextFocusUpId(showPhotos ? photosTab.getId() : videosTab.getId());
            emptyView.setNextFocusUpId(showPhotos ? photosTab.getId() : videosTab.getId());
            if (footerCloseButton != null) {
                footerCloseButton.setNextFocusUpId(
                        visibleItems.isEmpty() ? emptyView.getId() : grid.getId());
            }
        }
        if (emptyView != null) {
            emptyView.setText(showPhotos
                    ? "На телевизоре пока нет фотографий."
                    : "На телевизоре пока нет видео.");
        }
        updateControls();
    }

    private void requestMediaAreaFocus() {
        if (visibleItems.isEmpty() || grid == null || grid.getVisibility() != View.VISIBLE) {
            if (emptyView != null) emptyView.requestFocus();
        } else {
            grid.requestFocus();
            if (grid.getSelectedItemPosition() < 0) grid.setSelection(0);
        }
    }

    private void restoreMediaFocusAfterDelete(int preferredPosition) {
        if (dialog == null || !dialog.isShowing()) return;

        if (visibleItems.isEmpty()) {
            // If the last video was removed, move to photos; if no photos remain,
            // move to videos. This avoids leaving D-pad focus on a GridView hidden by setEmptyView().
            if ("video".equals(currentKind) && !photos.isEmpty()) {
                switchKind("photo");
            } else if ("photo".equals(currentKind) && !videos.isEmpty()) {
                switchKind("video");
            }
        }

        if (visibleItems.isEmpty()) {
            focusedItem = null;
            updateControls();
            if (emptyView != null) {
                emptyView.post(() -> {
                    if (dialog != null && dialog.isShowing() && emptyView.isShown()) {
                        emptyView.requestFocus();
                    } else if (photosTab != null) {
                        ("video".equals(currentKind) ? videosTab : photosTab).requestFocus();
                    }
                });
            }
            return;
        }

        int target = Math.max(0, Math.min(preferredPosition, visibleItems.size() - 1));
        if (grid != null) {
            grid.setSelection(target);
            grid.post(() -> {
                if (dialog == null || !dialog.isShowing()) return;
                if (grid.getVisibility() == View.VISIBLE && grid.getCount() > 0) {
                    grid.setSelection(target);
                    grid.requestFocus();
                    GalleryItem selected = visibleItems.get(target);
                    setFocusedItem(selected,
                            grid.getChildAt(target - grid.getFirstVisiblePosition()));
                } else {
                    requestMediaAreaFocus();
                }
            });
        }
    }

    private void setFocusedItem(GalleryItem item, View view) {
        if (focusedItem != null && focusedItem != item) {
            GalleryItem previous = focusedItem;
            previous.focused = false;
            int oldPosition = visibleItems.indexOf(previous);
            int firstVisible = grid.getFirstVisiblePosition();
            if (oldPosition >= firstVisible && oldPosition < firstVisible + grid.getChildCount()) {
                View oldView = grid.getChildAt(oldPosition - firstVisible);
                if (oldView != null) oldView.setBackground(itemBackground(previous.selected, false));
            }
        }
        focusedItem = item;
        item.focused = true;
        if (view != null) view.setBackground(itemBackground(item.selected, true));
    }

    private void toggleItemSelection(int position, View view) {
        if (position < 0 || position >= visibleItems.size()) return;
        GalleryItem item = visibleItems.get(position);
        setFocusedItem(item, view);
        item.selected = !item.selected;
        if (view != null) view.setBackground(itemBackground(item.selected, true));
        if (adapter != null) adapter.notifyDataSetChanged();
        updateControls();
    }

    private void toggleSelectAll() {
        boolean selectAll = false;
        for (GalleryItem item : visibleItems) {
            if (!item.selected) {
                selectAll = true;
                break;
            }
        }
        for (GalleryItem item : visibleItems) item.selected = selectAll;
        if (adapter != null) adapter.notifyDataSetChanged();
        updateControls();
    }

    private void updateControls() {
        int selected = selectedCount();
        if (selectAllButton != null) {
            selectAllButton.setText(!visibleItems.isEmpty() && selected == visibleItems.size()
                    ? "Снять выбор" : "Выбрать все");
        }
        if (previewButton != null) previewButton.setEnabled(selected == 1);
        if (deleteButton != null) {
            deleteButton.setText("Удалить (" + selected + ")");
            deleteButton.setEnabled(selected > 0);
        }
    }

    private int selectedCount() {
        int count = 0;
        for (GalleryItem item : visibleItems) if (item.selected) count++;
        return count;
    }

    private List<GalleryItem> selectedItems() {
        List<GalleryItem> result = new ArrayList<>();
        for (GalleryItem item : visibleItems) if (item.selected) result.add(item);
        return result;
    }

    private void previewSelected() {
        List<GalleryItem> selected = selectedItems();
        if (selected.size() != 1) {
            Toast.makeText(activity, "Для просмотра выберите один файл.", Toast.LENGTH_SHORT).show();
            return;
        }
        showPreview(selected.get(0));
    }

    private void confirmDeleteSelected() {
        List<GalleryItem> selected = selectedItems();
        if (selected.isEmpty()) return;
        String type = "video".equals(currentKind) ? "видео" : "фото";
        new AlertDialog.Builder(activity)
                .setTitle("Удалить выбранные " + type + "?")
                .setMessage("Будет удалено файлов: " + selected.size()
                        + ". Отменить удаление после подтверждения нельзя.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (d, which) -> performDelete(selected))
                .show();
    }

    private void performDelete(List<GalleryItem> selected) {
        final int previousPosition = grid == null ? 0 : Math.max(0, grid.getSelectedItemPosition());
        background.execute(() -> {
            int deleted = 0;
            List<String> failed = new ArrayList<>();
            for (GalleryItem item : selected) {
                if (deleteMediaFile(item.file, item.video)) {
                    deleted++;
                    photos.remove(item);
                    videos.remove(item);
                } else {
                    failed.add(item.file.getName());
                }
            }
            final int count = deleted;
            final String failedNames = failed.isEmpty() ? "" : "\nНе удалено: " + String.join(", ", failed);
            activity.runOnUiThread(() -> {
                if (dialog == null || !dialog.isShowing()) return;
                if (adapter != null) adapter.notifyDataSetChanged();
                photosTab.setText("Фото (" + photos.size() + ")");
                videosTab.setText("Видео (" + videos.size() + ")");
                updateControls();
                restoreMediaFocusAfterDelete(previousPosition);
                Toast.makeText(activity, "Удалено файлов: " + count + failedNames, Toast.LENGTH_LONG).show();
            });
        });
    }

    private boolean deleteMediaFile(File file, boolean video) {
        if (file == null || !file.isFile()) return false;
        String name = file.getName();
        long length = file.length();
        long modified = file.lastModified();

        boolean deleted = file.delete();
        if (!deleted) {
            File trash = new File(activity.getCacheDir(), "photoframe-deleted-media");
            if (!trash.isDirectory() && !trash.mkdirs()) return false;
            File staged = new File(trash,
                    Long.toHexString(System.nanoTime()) + "-" + Integer.toHexString(name.hashCode()) + ".tmp");
            if (file.renameTo(staged)) {
                deleted = true;
                if (!staged.delete()) {
                    android.util.Log.w("PhotoFrameTV", "Deferred media cleanup: " + staged.getName());
                }
            } else {
                deleted = file.delete();
            }
        }

        if (deleted && video) {
            String key = Integer.toHexString((name + ":" + length + ":" + modified).hashCode()) + ".jpg";
            File thumbnail = new File(new File(activity.getFilesDir(), "media-thumbnails"), key);
            if (thumbnail.isFile()) thumbnail.delete();
        }
        return deleted;
    }

    private void showPreview(GalleryItem item) {
        if (item == null || previewOverlay != null) return;

        previewItems = getAllMediaItems();
        previewIndex = previewItems.indexOf(item);
        if (previewIndex < 0) {
            previewItems.add(item);
            previewIndex = previewItems.size() - 1;
        }

        // Suspend MediaMetadataRetriever while video plays. It can occupy the same
        // limited decoder/CPU resources that the TV needs for smooth playback.
        if (background != null) {
            background.shutdownNow();
            background = null;
        }

        previewPreviousVolume = sharedVideoPlayer == null ? 0f : sharedVideoPlayer.getVolume();
        previewPlayerVisibility = slideshowPlayerView == null ? View.GONE : slideshowPlayerView.getVisibility();
        previousControlPanelVisibility = mainControlPanel == null
                ? View.GONE : mainControlPanel.getVisibility();
        previewRoot = slideshowPlayerView != null && slideshowPlayerView.getParent() instanceof ViewGroup
                ? (ViewGroup) slideshowPlayerView.getParent()
                : (ViewGroup) activity.findViewById(android.R.id.content);

        // Hide the gallery Dialog, but keep its grid and current position alive.
        galleryHiddenForPreview = dialog != null && dialog.isShowing();
        if (galleryHiddenForPreview) dialog.hide();

        previewOverlay = new FrameLayout(activity);
        previewOverlay.setBackgroundColor(Color.BLACK);
        previewOverlay.setFocusable(true);
        previewOverlay.setFocusableInTouchMode(true);
        previewOverlay.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        previewOverlay.setOnKeyListener((v, keyCode, event) -> handlePreviewKey(keyCode, event));
        if (previewRoot != null) {
            previewRoot.addView(previewOverlay, new ViewGroup.LayoutParams(-1, -1));
        }

        displayPreviewItem(previewItems.get(previewIndex));
        previewOverlay.requestFocus();
    }

    private List<GalleryItem> getAllMediaItems() {
        List<GalleryItem> all = new ArrayList<>(photos.size() + videos.size());
        all.addAll(photos);
        all.addAll(videos);
        all.sort((a, b) -> Long.compare(b.file.lastModified(), a.file.lastModified()));
        return all;
    }

    private boolean handlePreviewKey(int keyCode, android.view.KeyEvent event) {
        if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
            return keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                    || keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    || keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    || keyCode == android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                    || keyCode == android.view.KeyEvent.KEYCODE_BACK
                    || keyCode == android.view.KeyEvent.KEYCODE_ESCAPE;
        }
        if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;

        if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                || keyCode == android.view.KeyEvent.KEYCODE_ESCAPE) {
            closeFullscreenPreview();
            return true;
        }
        if (event.getRepeatCount() > 0) {
            return keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                    || keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    || keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    || keyCode == android.view.KeyEvent.KEYCODE_MEDIA_NEXT;
        }
        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            navigatePreview(-1);
            return true;
        }
        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == android.view.KeyEvent.KEYCODE_MEDIA_NEXT) {
            navigatePreview(1);
            return true;
        }
        return false;
    }

    private void navigatePreview(int delta) {
        if (previewItems.isEmpty()) return;
        previewIndex = Math.floorMod(previewIndex + delta, previewItems.size());
        displayPreviewItem(previewItems.get(previewIndex));
    }

    private void displayPreviewItem(GalleryItem item) {
        if (previewOverlay == null || item == null) return;
        previewOverlay.removeAllViews();

        String kind = item.video ? "video" : "photo";
        if (!kind.equals(currentKind)) switchKind(kind);
        int selectedPosition = visibleItems.indexOf(item);
        if (selectedPosition >= 0 && grid != null) {
            grid.setSelection(selectedPosition);
            focusedItem = item;
            item.focused = true;
            if (adapter != null) adapter.notifyDataSetChanged();
        }

        if (item.video) {
            if (sharedVideoPlayer == null || slideshowPlayerView == null) {
                TextView unavailable = new TextView(activity);
                unavailable.setText("Видеоплеер недоступен.");
                unavailable.setTextColor(Color.WHITE);
                unavailable.setGravity(Gravity.CENTER);
                previewOverlay.setBackgroundColor(Color.BLACK);
                previewOverlay.addView(unavailable, new FrameLayout.LayoutParams(-1, -1));
                return;
            }

            // Keep the original slideshow PlayerView attached to the original Activity window.
            // Reusing its existing SurfaceView avoids a second decoder and surface re-creation.
            previewOverlay.setBackgroundColor(Color.TRANSPARENT);
            slideshowPlayerView.setUseController(false);
            slideshowPlayerView.setVisibility(View.VISIBLE);
            if (mainControlPanel != null) mainControlPanel.setVisibility(View.GONE);

            sharedVideoPlayer.setVolume(1f);
            sharedVideoPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(item.file)));
            sharedVideoPlayer.prepare();
            sharedVideoPlayer.play();
        } else {
            if (sharedVideoPlayer != null) {
                sharedVideoPlayer.pause();
                sharedVideoPlayer.stop();
            }
            if (slideshowPlayerView != null) slideshowPlayerView.setVisibility(View.GONE);
            previewOverlay.setBackgroundColor(Color.BLACK);

            ImageView image = new ImageView(activity);
            image.setBackgroundColor(Color.BLACK);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Bitmap bitmap = loadBitmap(item.file, 2560, 1440);
            if (bitmap != null) image.setImageBitmap(bitmap);
            previewOverlay.addView(image, new FrameLayout.LayoutParams(-1, -1));
        }
    }

    private void closeFullscreenPreview() {
        if (previewOverlay == null) return;
        if (sharedVideoPlayer != null) {
            sharedVideoPlayer.pause();
            sharedVideoPlayer.stop();
            sharedVideoPlayer.setVolume(previewPreviousVolume);
        }
        if (slideshowPlayerView != null) {
            slideshowPlayerView.setUseController(false);
            slideshowPlayerView.setVisibility(previewPlayerVisibility);
        }
        if (mainControlPanel != null) {
            mainControlPanel.setVisibility(previousControlPanelVisibility);
        }
        if (previewRoot != null) previewRoot.removeView(previewOverlay);

        previewOverlay = null;
        previewRoot = null;
        previewItems.clear();
        previewIndex = -1;

        if (galleryHiddenForPreview && dialog != null) {
            galleryHiddenForPreview = false;
            dialog.show();
            background = Executors.newSingleThreadExecutor();
            for (GalleryItem media : visibleItems) {
                if (media.thumbnail == null) media.loading = false;
            }
            if (adapter != null) adapter.notifyDataSetChanged();
            if (grid != null) grid.requestFocus();
        }
    }

    private Bitmap loadThumbnail(GalleryItem item) {
        if (item.video) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(item.file.getAbsolutePath());
                if (Build.VERSION.SDK_INT >= 27) {
                    Bitmap frame = retriever.getScaledFrameAtTime(1000000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 270);
                    if (frame != null) return frame;
                    return retriever.getScaledFrameAtTime(0L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 270);
                }
                Bitmap frame = retriever.getFrameAtTime(1000000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (frame != null) return frame;
                return retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            } catch (Exception e) {
                android.util.Log.w("PhotoFrameTV", "Video thumbnail failed: " + item.file.getName(), e);
                return null;
            } finally {
                try { retriever.release(); } catch (Exception ignored) { }
            }
        }
        return loadBitmap(item.file, 480, 320);
    }

    private Bitmap loadBitmap(File file, int targetWidth, int targetHeight) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= targetWidth
                && bounds.outHeight / (sample * 2) >= targetHeight) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private GradientDrawable tabBackground(boolean selected, boolean focused) {
        int[] colors;
        int border;
        int stroke;
        if (focused) {
            colors = new int[]{0xFFFFE08A, 0xFFE7A52F};
            border = 0xFFFFFFFF;
            stroke = 4;
        } else if (selected) {
            colors = new int[]{0xFF168D88, 0xFF11656C};
            border = 0xFF4ADAC0;
            stroke = 2;
        } else {
            colors = new int[]{0xFF26364B, 0xFF1A293D};
            border = 0xFF3B4D65;
            stroke = 1;
        }
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors);
        shape.setCornerRadius(dp(18));
        shape.setStroke(dp(stroke), border);
        return shape;
    }

    private void applyTabStyle(Button tab, boolean selected, boolean focused) {
        if (tab == null) return;
        tab.setBackground(tabBackground(selected, focused));
        tab.setTextColor(focused ? 0xFF172437 : selected ? Color.WHITE : 0xFFB7C4D5);
        tab.setTypeface(null, focused ? 1 : 0);
        tab.setElevation(focused ? dp(10) : 0);
    }

    private GradientDrawable itemBackground(boolean selected, boolean focused) {
        int[] colors = focused
                ? new int[]{0xFF426E97, 0xFF254361}
                : selected
                    ? new int[]{0xFF176B60, 0xFF12483F}
                    : new int[]{0xFF26364B, 0xFF172437};
        int border = focused ? 0xFFFFD36E : selected ? 0xFF25E0B8 : 0xFF3B4D65;
        GradientDrawable shape = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, colors);
        shape.setCornerRadius(dp(12));
        shape.setStroke(dp(focused ? 4 : selected ? 2 : 1), border);
        return shape;
    }

    private GradientDrawable buttonBackground(boolean focused) {
        GradientDrawable shape = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                focused ? new int[]{0xFFFFE08A, 0xFFE7A52F}
                        : new int[]{0xFF3389C7, 0xFF225B91});
        shape.setCornerRadius(dp(18));
        shape.setStroke(dp(focused ? 4 : 2),
                focused ? 0xFFFFFFFF : 0xFF86B5E5);
        return shape;
    }

    private Button button(String text) {
        Button button = new Button(activity);
        button.setText(text);
        button.setTextColor(Color.WHITE);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setBackground(buttonBackground(false));
        button.setOnFocusChangeListener((v, focused) -> {
            button.setBackground(buttonBackground(focused));
            button.setTextColor(focused ? 0xFF172437 : Color.WHITE);
            button.setTypeface(null, focused ? 1 : 0);
            button.setScaleX(focused ? 1.035f : 1f);
            button.setScaleY(focused ? 1.035f : 1f);
            button.setElevation(focused ? dp(12) : 0);
        });
        button.setOnKeyListener((view, keyCode, event) -> {
            int key = keyCode;
            if (key == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || key == android.view.KeyEvent.KEYCODE_ENTER
                    || key == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                    view.performClick();
                }
                return true;
            }
            return false;
        });
        return button;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private final class GalleryAdapter extends BaseAdapter {
        private List<GalleryItem> items;

        GalleryAdapter(List<GalleryItem> items) {
            this.items = items;
        }

        void setItems(List<GalleryItem> items) {
            this.items = items;
            notifyDataSetChanged();
        }

        @Override public int getCount() {
            return items.size();
        }

        @Override public Object getItem(int position) {
            return items.get(position);
        }

        @Override public long getItemId(int position) {
            return items.get(position).file.getAbsolutePath().hashCode();
        }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            GalleryItem item = items.get(position);
            LinearLayout cell = new LinearLayout(activity);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setPadding(dp(5), dp(5), dp(5), dp(5));
            cell.setFocusable(false);
            cell.setFocusableInTouchMode(false);
            cell.setBackground(itemBackground(item.selected, item.focused));

            FrameLayout frame = new FrameLayout(activity);
            frame.setBackgroundColor(0xFF111C2B);
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundColor(0xFF111C2B);
            image.setTag(item);
            if (item.thumbnail != null) {
                image.setImageBitmap(item.thumbnail);
            } else {
                image.setImageResource(android.R.drawable.ic_menu_gallery);
                if (!item.loading && background != null && !background.isShutdown()) {
                    item.loading = true;
                    background.execute(() -> {
                        Bitmap thumbnail = loadThumbnail(item);
                        item.thumbnail = thumbnail;
                        item.loading = false;
                        activity.runOnUiThread(() -> {
                            if (dialog != null && dialog.isShowing() && image.getTag() == item) {
                                if (thumbnail != null) image.setImageBitmap(thumbnail);
                                else image.setImageResource(android.R.drawable.ic_menu_report_image);
                            }
                        });
                    });
                }
            }
            frame.addView(image, new FrameLayout.LayoutParams(-1, -1));

            if (item.video) {
                TextView play = new TextView(activity);
                play.setText("▶");
                play.setTextSize(25);
                play.setTextColor(Color.WHITE);
                play.setGravity(Gravity.CENTER);
                play.setBackgroundColor(0x66091420);
                frame.addView(play, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
            }

            if (item.selected) {
                TextView check = new TextView(activity);
                check.setText("✓");
                check.setTextSize(22);
                check.setTypeface(null, 1);
                check.setTextColor(Color.WHITE);
                check.setGravity(Gravity.CENTER);
                GradientDrawable badge = new GradientDrawable();
                badge.setShape(GradientDrawable.OVAL);
                badge.setColor(0xFF18B99D);
                badge.setStroke(dp(2), Color.WHITE);
                check.setBackground(badge);
                FrameLayout.LayoutParams checkParams =
                        new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP | Gravity.RIGHT);
                checkParams.setMargins(0, dp(6), dp(6), 0);
                frame.addView(check, checkParams);
            }
            cell.addView(frame, new LinearLayout.LayoutParams(-1, dp(104)));

            TextView name = new TextView(activity);
            name.setText(item.file.getName());
            name.setTextColor(0xFFE6EDF7);
            name.setTextSize(12);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            name.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, dp(28));
            nameParams.topMargin = dp(3);
            cell.addView(name, nameParams);

            return cell;
        }
    }
}