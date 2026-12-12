package com.dazewell.gram.videonote;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.utils.recorder.round.RoundVideoSession.CameraResolution;
import org.telegram.utils.recorder.round.RoundVideoSession.OutputResolution;
import org.telegram.utils.settings.SharedSettings;

import com.dazewell.gram.helpers.RecordingLimitVibration;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.config.CellGroup;
import tw.nekomimi.nekogram.config.cell.AbstractConfigCell;
import tw.nekomimi.nekogram.config.cell.ConfigCellCustom;
import tw.nekomimi.nekogram.config.cell.ConfigCellDivider;
import tw.nekomimi.nekogram.config.cell.ConfigCellHeader;
import tw.nekomimi.nekogram.config.cell.ConfigCellSelectBox;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextCheck;
import tw.nekomimi.nekogram.settings.BaseNekoXSettingsActivity;
import xyz.nextalone.nagram.NaConfig;

public final class VideoMessagesSettingsActivity extends BaseNekoXSettingsActivity {
    private final CellGroup group = new CellGroup(this);
    private final AbstractConfigCell camera2, output, capture, bitrate;
    private BaseListAdapter adapter;

    public VideoMessagesSettingsActivity() {
        NaConfig config = NaConfig.INSTANCE;
        group.appendCell(new ConfigCellHeader(getString(R.string.CameraSettings)));
        group.appendCell(new ConfigCellSelectBox(null, config.getCameraInVideoMessages(), new String[]{
                getString(R.string.CameraInVideoMessagesFront), getString(R.string.CameraInVideoMessagesRear),
                getString(R.string.CameraInVideoMessagesAsk)
        }, null));
        group.appendCell(new ConfigCellTextCheck(config.getVideoMessagesResetZoomOnSwitch()));
        group.appendCell(new ConfigCellDivider());

        group.appendCell(new ConfigCellHeader(getString(R.string.VideoMessagesRecording)));
        group.appendCell(new ConfigCellTextCheck(config.getVideoMessagesHoldToSend(), getString(R.string.VideoMessagesHoldToSendNotice)));
        group.appendCell(new ConfigCellTextCheck(config.getVideoMessagesSpoiler(), getString(R.string.VideoMessagesSpoilerNotice)));
        // NagramX: 1 minute == 1 segment only while a round video segment cuts at 60s (the t >= 59500 rollover
        // check in ChatActivityEnterView) -- if the per-segment cap ever becomes configurable, these labels are
        // the one place that must change with it. Never offer 1 here, whatever the list starts at: a
        // ceiling of 1 would leave infiniteVideoSegments < ceiling - 1 permanently false, i.e. a toggle that
        // turns on in the camera popup and silently does nothing. 0 is Unlimited (see
        // ChatActivityEnterView.getInfiniteVideoMaxSegments()).
        group.appendCell(new ConfigCellSelectBox(null, config.getInfiniteRecordingCeiling(), new String[]{
                getString(R.string.InfiniteRecordingCeiling10Min),
                getString(R.string.InfiniteRecordingCeiling15Min),
                getString(R.string.InfiniteRecordingCeiling20Min),
                getString(R.string.InfiniteRecordingCeiling30Min),
                getString(R.string.InfiniteRecordingCeiling60Min),
                getString(R.string.InfiniteRecordingCeilingUnlimited)
        }, new int[]{10, 15, 20, 30, 60, 0}, getString(R.string.InfiniteRecordingCeilingNotice), null));
        group.appendCell(new ConfigCellDivider());

        group.appendCell(new ConfigCellHeader(getString(R.string.VideoMessagesVibration)));
        String[] levels = {getString(R.string.VideoMessagesVibrationOff), getString(R.string.VideoMessagesVibrationLight),
                getString(R.string.VideoMessagesVibrationMedium), getString(R.string.VideoMessagesVibrationStrong)};
        group.appendCell(new ConfigCellSelectBox(null, config.getVideoMessagesWarningVibration(), levels,
                null, getString(R.string.VideoMessagesWarningVibrationNotice), null));
        group.appendCell(new ConfigCellSelectBox(null, config.getVideoMessagesCutVibration(), levels,
                null, getString(R.string.VideoMessagesCutVibrationNotice), null));
        group.appendCell(new ConfigCellDivider());

        group.appendCell(new ConfigCellHeader(getString(R.string.Quality)));
        // Keep the link key for old pins, without binding it to the retired NaConfig switch.
        camera2 = group.appendCell(new ConfigCellCustom("VideoMessagesCamera2", CellGroup.ITEM_TYPE_TEXT_CHECK, true));
        output = qualityRow("RoundVideoOutputResolution");
        capture = qualityRow("RoundVideoCameraResolution");
        bitrate = qualityRow("RoundVideoBitrate");
        group.appendCell(new ConfigCellDivider());
        addRowsToMap(group);
    }

    private AbstractConfigCell qualityRow(String key) {
        return group.appendCell(new ConfigCellCustom(key, CellGroup.ITEM_TYPE_TEXT_SETTINGS_CELL, true) {
            @Override
            public boolean isEnabled() {
                return SharedConfig.isUsingCamera2(currentAccount);
            }
        });
    }

    @Override
    protected CellGroup getCellGroup() {
        return group;
    }

    @Override
    protected RecyclerListView.SelectionAdapter getListAdapter() {
        return adapter;
    }

    @Override
    protected String getSettingsPrefix() {
        return "chat"; // Existing links and pins are identified by both the prefix and the row key.
    }

    @Override
    public int getBaseGuid() {
        return 17000;
    }

    @Override
    public int getDrawable() {
        return R.drawable.msg_video;
    }

    @Override
    public String getTitle() {
        return getString(R.string.VideoMessagesSettings);
    }

    @Override
    public View createView(Context context) {
        View root = super.createView(context);
        adapter = new BaseListAdapter(context) {
            // Starting camera shares its view type with the dimmed quality rows.
            @Override
            protected void onBindDefaultViewHolder(RecyclerView.ViewHolder holder, int position) {
                if (holder.itemView instanceof TextSettingsCell cell) cell.setEnabled(true);
            }

            @Override
            protected void onBindCustomViewHolder(RecyclerView.ViewHolder holder, int position) {
                AbstractConfigCell row = group.rows.get(position);
                if (row == camera2) {
                    TextCheckCell cell = (TextCheckCell) holder.itemView;
                    cell.setTextAndValueAndCheck(getString(R.string.VideoMessagesCamera2),
                            getString(R.string.VideoMessagesCamera2Notice), SharedConfig.isUsingCamera2(currentAccount), true, true, true);
                    cell.setEnabled(true, null);
                    return;
                }
                TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                cell.setCanDisable(true);
                String value = row == output ? RoundVideoEncoding.outputResolution().getSize() + "p"
                        : row == capture ? captureLabel(RoundVideoEncoding.cameraResolution())
                        : bitrateLabel(RoundVideoEncoding.selectedBitrate());
                cell.setTextAndValue(getString(getRowKey(position)), value, group.needSetDivider(row));
                cell.setEnabled(row.isEnabled());
            }
        };
        listView.setAdapter(adapter);
        setupDefaultListeners();
        group.callBackSettingsChanged = this::onSettingChanged;
        return root;
    }

    private static String captureLabel(CameraResolution resolution) {
        return getString(switch (resolution) {
            case HIGH -> R.string.RoundVideoCameraResolutionHigh;
            case MEDIUM -> R.string.RoundVideoCameraResolutionMedium;
            case LOW -> R.string.RoundVideoCameraResolutionLow;
        });
    }

    private static String bitrateLabel(int rate) {
        return switch (rate) {
            case 1_000_000 -> "1 Mbps";
            case 1_200_000 -> "1.2 Mbps";
            case 2_000_000 -> "2 Mbps";
            default -> rate / 1000 + " kbps";
        };
    }

    @Override
    protected void onCustomCellClick(View view, int position, float x, float y) {
        AbstractConfigCell row = group.rows.get(position);
        if (!row.isEnabled()) return;
        if (row == camera2) {
            SharedConfig.toggleUseCamera2(currentAccount);
            updateRows();
            return;
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(getParentActivity());
        dialog.setTitle(getString(getRowKey(position)));
        if (row == output) {
            OutputResolution[] options = OutputResolution.values();
            String[] labels = new String[options.length];
            for (int i = 0; i < options.length; i++) labels[i] = options[i].getSize() + "p";
            dialog.setItems(labels, (d, i) -> {
                SharedSettings.roundVideoOutputResolution.set(options[i]);
                updateRows();
            });
        } else if (row == capture) {
            CameraResolution[] options = CameraResolution.values();
            String[] labels = new String[options.length];
            for (int i = 0; i < options.length; i++) labels[i] = captureLabel(options[i]);
            dialog.setItems(labels, (d, i) -> {
                SharedSettings.roundVideoCameraResolution.set(options[i]);
                updateRows();
            });
        } else if (row == bitrate) {
            int[] options = RoundVideoEncoding.bitrates();
            String[] labels = new String[options.length];
            for (int i = 0; i < options.length; i++) labels[i] = bitrateLabel(options[i]);
            dialog.setItems(labels, (d, i) -> {
                SharedSettings.roundVideoVideoBitrate.set(options[i]);
                updateRows();
            });
        }
        showDialog(dialog.create());
    }

    @Override
    protected String getRowValue(int position) {
        return position == group.rows.indexOf(camera2)
                ? Boolean.toString(SharedConfig.isUsingCamera2(currentAccount)) : super.getRowValue(position);
    }

    @Override
    public void importToRow(String key, String value, Runnable unknown) {
        // The old backup links still name the NaConfig key. Only the shared choice is writable now.
        if (!"VideoMessagesCamera2".equals(key)) {
            super.importToRow(key, value, unknown);
            return;
        }
        if (getParentActivity() == null || !("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value))) {
            scrollToRow(key, unknown);
            return;
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(getParentActivity());
        dialog.setTitle(getString(R.string.ImportSettings));
        dialog.setMessage(getString(R.string.ImportSettingsAlert));
        dialog.setNegativeButton(getString(R.string.Cancel), (d, i) -> scrollToRow(key, unknown));
        dialog.setPositiveButton(getString(R.string.Import), (d, i) -> {
            SharedSettings.roundVideoCamera2Enabled.set(Boolean.parseBoolean(value));
            updateRows();
            scrollToRow(key, unknown);
        });
        showDialog(dialog.create());
    }

    @Override
    protected void onConfigImported(String key, Object value) {
        onSettingChanged(key, value);
    }

    private void onSettingChanged(String key, Object value) {
        if (key.equals(NaConfig.INSTANCE.getVideoMessagesHoldToSend().getKey())) {
            VideoHoldToSend.resetHints();
        } else if (key.equals(NaConfig.INSTANCE.getVideoMessagesWarningVibration().getKey())) {
            previewRecordingLimitVibration((int) value, true);
        } else if (key.equals(NaConfig.INSTANCE.getVideoMessagesCutVibration().getKey())) {
            previewRecordingLimitVibration((int) value, false);
        }
    }

    // NagramX: fires the level a user just picked in either recording-limit vibration row, so the setting
    // is self-explanatory without a 60-second recording. Goes through the same RecordingLimitVibration path
    // the real warning/cutoff use -- a working preview can never coexist with a broken one -- then, since
    // the buzz always fires regardless of what the device reports, separately informs why it may not have
    // been felt. Level == OFF stays silent with no bulletin: that's the correct result of picking Off.
    private void previewRecordingLimitVibration(int level, boolean warning) {
        // ConfigCellSelectBox calls getParentLayout().rebuildFragments(0) immediately before running this
        // callback, so the fragment view is mid-rebuild -- read it now rather than capturing it earlier.
        // It can still come back null while that rebuild is in flight; fall back to the decor view so
        // fire()'s performHapticFeedback fallback has something to call if the Vibrator route is dead too.
        View view = getFragmentView();
        if (view == null && getParentActivity() != null) {
            view = getParentActivity().getWindow().getDecorView();
        }
        if (warning) {
            RecordingLimitVibration.fireWarningPreview(level, view);
        } else {
            RecordingLimitVibration.fire(level, view);
        }
        if (level == RecordingLimitVibration.OFF) {
            return;
        }
        if (NekoConfig.disableVibration.Bool()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, getString(R.string.VideoMessagesVibrationPreviewDisabled)).show();
            return;
        }
        if (getParentActivity() != null && Settings.System.getInt(getParentActivity().getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, getString(R.string.VideoMessagesVibrationPreviewMayNotFeelIt)).show();
            return;
        }
        Vibrator vibrator = AndroidUtilities.getVibrator();
        if (vibrator == null || !vibrator.hasVibrator()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, getString(R.string.VideoMessagesVibrationPreviewMayNotFeelIt)).show();
        }
    }
}
