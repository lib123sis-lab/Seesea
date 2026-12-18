// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.theme

import org.fcitx.fcitx5.android.data.theme.*

import android.app.TimePickerDialog
import android.content.Context
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.CharacterScenePolicy.Mode
import java.util.Locale

/** Settings-hosted controls. Only existing atlas poses; never changes IME modes. */
object CharacterInteractionDialog {
    private val modes=listOf(Mode.AUTO,Mode.SLEEP,Mode.WORK,Mode.PLAY,Mode.REST)
    fun show(context:Context,artwork:MascotArtworkView,current:()->Boolean) {
        if(!current())return
        val prefs=PreferenceManager.getDefaultSharedPreferences(context)
        val modeNames=arrayOf(
            context.getString(R.string.i18n_theme_mode_auto),
            context.getString(R.string.i18n_theme_mode_sleep),
            context.getString(R.string.i18n_theme_mode_work),
            context.getString(R.string.i18n_theme_mode_play),
            context.getString(R.string.i18n_theme_mode_rest)
        )
        val actions=arrayOf(
            context.getString(R.string.i18n_theme_action_character_state),
            context.getString(R.string.i18n_theme_action_preview_poses),
            context.getString(R.string.i18n_theme_action_preview_actions),
            context.getString(R.string.i18n_theme_action_sleep_schedule),
            context.getString(R.string.i18n_theme_action_toggle_motion),
            context.getString(R.string.i18n_theme_action_reset_routine)
        )
        org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(context.getString(R.string.i18n_theme_title_controls,artwork.sceneDescription()))
                    .setItems(actions){_,index -> if(current())when(index) {
                        0->org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(context.getString(R.string.i18n_theme_title_state))
                            .setSingleChoiceItems(modeNames,modes.indexOf(CharacterScenePreferences.mode(prefs))) {dialog,choice ->
                                if(current())prefs.edit().putString(CharacterScenePreferences.MODE,modes[choice].name).apply()
                                dialog.dismiss()
                            }.setNegativeButton(context.getString(R.string.i18n_theme_common_cancel),null).show()
                        1->preview(context,current)
                        2->previewActions(context,current)
                        3->{
                            val schedule=CharacterScenePreferences.schedule(prefs)
                            val labels=arrayOf(
                                context.getString(R.string.i18n_theme_schedule_start,time(schedule.edge(0))),
                                context.getString(R.string.i18n_theme_schedule_end,time(schedule.edge(1)))
                            )
                            org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(context.getString(R.string.i18n_theme_title_sleep_schedule))
                                .setItems(labels){_,edge -> if(current()) {
                                    val minute=schedule.edge(edge)
                                    TimePickerDialog(context,{_,hour,min ->
                                        if(current())prefs.edit().putInt(CharacterScenePreferences.edgeKeys[edge],hour*60+min).apply()
                                    },minute/60,minute%60,true).show()
                                }}.setNegativeButton(context.getString(R.string.i18n_theme_common_close),null).show()
                        }
                        4->{
                            val enabled=prefs.getBoolean("penguin_animation",true)
                            org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(context.getString(R.string.i18n_theme_title_motion))
                                .setMessage(context.getString(R.string.i18n_theme_message_motion))
                                .setPositiveButton(if(enabled)context.getString(R.string.i18n_theme_action_motion_off) else context.getString(R.string.i18n_theme_action_motion_on)) {_,_ ->
                                    if(current())prefs.edit().putBoolean("penguin_animation",!enabled).apply()
                                }.setNegativeButton(context.getString(R.string.i18n_theme_common_cancel),null).show()
                        }
                        5->org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(context.getString(R.string.i18n_theme_title_reset_routine))
                            .setMessage(context.getString(R.string.i18n_theme_message_reset_routine))
                            .setPositiveButton(context.getString(R.string.i18n_theme_action_restore)) {_,_ ->if(current())CharacterScenePreferences.reset(prefs)}
                            .setNegativeButton(context.getString(R.string.i18n_theme_common_cancel),null).show()
                    }}.setNegativeButton(context.getString(R.string.i18n_theme_common_close),null).show()
    }
    private fun actionLabels(context:Context)=linkedMapOf(
        CharacterActionPolicy.Action.WELCOME to context.getString(R.string.i18n_theme_action_welcome),
        CharacterActionPolicy.Action.SMILE to context.getString(R.string.i18n_theme_action_smile),
        CharacterActionPolicy.Action.THINKING to context.getString(R.string.i18n_theme_action_thinking),
        CharacterActionPolicy.Action.FOCUSED to context.getString(R.string.i18n_theme_action_focused),
        CharacterActionPolicy.Action.SUCCESS to context.getString(R.string.i18n_theme_action_success),
        CharacterActionPolicy.Action.WARNING to context.getString(R.string.i18n_theme_action_warning),
        CharacterActionPolicy.Action.CONFUSED to context.getString(R.string.i18n_theme_action_confused),
        CharacterActionPolicy.Action.SURPRISED to context.getString(R.string.i18n_theme_action_surprised),
        CharacterActionPolicy.Action.SHY to context.getString(R.string.i18n_theme_action_shy),
        CharacterActionPolicy.Action.PROUD to context.getString(R.string.i18n_theme_action_proud),
        CharacterActionPolicy.Action.ANGRY to context.getString(R.string.i18n_theme_action_angry),
        CharacterActionPolicy.Action.STRETCH to context.getString(R.string.i18n_theme_action_stretch),
        CharacterActionPolicy.Action.RESTING to context.getString(R.string.i18n_theme_action_resting),
        CharacterActionPolicy.Action.CELEBRATION to context.getString(R.string.i18n_theme_action_celebration),
        CharacterActionPolicy.Action.GOODBYE to context.getString(R.string.i18n_theme_action_goodbye),
        CharacterActionPolicy.Action.TYPING to context.getString(R.string.i18n_theme_action_typing_frames),
        CharacterActionPolicy.Action.WRITING to context.getString(R.string.i18n_theme_action_writing_frames),
        CharacterActionPolicy.Action.LISTENING to context.getString(R.string.i18n_theme_scene_listening),
        CharacterActionPolicy.Action.TRANSLATING to context.getString(R.string.i18n_theme_action_translating_frames),
        CharacterActionPolicy.Action.READING to context.getString(R.string.i18n_theme_action_reading_frames),
        CharacterActionPolicy.Action.CALCULATING to context.getString(R.string.i18n_theme_action_calculating_frames)
    )

    /** Plays one extension action on a throwaway mascot so the user can see it before enabling. */
    private fun previewActions(context: Context, current: () -> Boolean) {
        val labels = actionLabels(context)
        val actions = labels.keys.toList()
        val names = labels.values.toTypedArray()
        org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(context.getString(R.string.i18n_theme_title_preview_actions))
            .setItems(names) { _, index ->
                if (!current()) return@setItems
                val action = actions[index]
                val density = context.resources.displayMetrics.density
                val art = MascotArtworkView(context).apply {
                    // Every action keeps its own stance, so the list never looks like one pose
                    // repeated even when the pack has no frame sheet for that action.
                    pose = basePose(action)
                    // The preview is a shop window: on the original theme there is nothing to
                    // preview, so use a real character instead of hiding the artwork entirely.
                    if (currentFamily(context) == 3) family = 1
                    hideWhenOriginal = true
                }
                // The dialog is not attached or focused yet at this point: queue the action and
                // keep it looping so the preview never freezes on the frame it started with.
                art.playActionWhenReady(action, loop = true)
                val root = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((24 * density).toInt(), 0, (24 * density).toInt(), (16 * density).toInt())
                    addView(art, LinearLayout.LayoutParams(-1, (220 * density).toInt()))
                    addView(TextView(context).apply {
                        text = context.getString(R.string.i18n_theme_message_preview_actions)
                    })
                }
                org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(names[index]).setView(root)
                    .setPositiveButton(context.getString(R.string.i18n_theme_common_close), null)
                    .setOnDismissListener { art.stopPreview() }
                    .show()
            }.setNegativeButton(context.getString(R.string.i18n_theme_common_cancel), null).show()
    }
    private fun currentFamily(context: Context): Int {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val explicit = listOf("normal_mode_theme", "light_mode_theme", "dark_mode_theme", "follow_system_dark_mode").any(prefs::contains)
        return ThemeChoice.selected(
            prefs.getBoolean("penguin_theme_enabled", !explicit),
            prefs.getString("mascot_theme", "Penguin")
        )
    }

    /** Stance used underneath an extended action when no sheet is available or motion is off. */
    private fun basePose(action: CharacterActionPolicy.Action): MascotArtworkView.Pose = when (action) {
        CharacterActionPolicy.Action.TYPING -> MascotArtworkView.Pose.Typing
        CharacterActionPolicy.Action.CALCULATING -> MascotArtworkView.Pose.Typing
        CharacterActionPolicy.Action.WRITING -> MascotArtworkView.Pose.Writing
        CharacterActionPolicy.Action.READING -> MascotArtworkView.Pose.Translation
        CharacterActionPolicy.Action.LISTENING -> MascotArtworkView.Pose.Headphones
        CharacterActionPolicy.Action.TRANSLATING -> MascotArtworkView.Pose.Translation
        CharacterActionPolicy.Action.CLIPBOARD -> MascotArtworkView.Pose.Translation
        CharacterActionPolicy.Action.THINKING -> MascotArtworkView.Pose.Translation
        CharacterActionPolicy.Action.RESTING -> MascotArtworkView.Pose.Sleeping
        CharacterActionPolicy.Action.STRETCH -> MascotArtworkView.Pose.Waving
        CharacterActionPolicy.Action.WELCOME -> MascotArtworkView.Pose.Waving
        CharacterActionPolicy.Action.CELEBRATION -> MascotArtworkView.Pose.Waving
        CharacterActionPolicy.Action.SMILE -> MascotArtworkView.Pose.Waving
        CharacterActionPolicy.Action.PROUD -> MascotArtworkView.Pose.Waving
        CharacterActionPolicy.Action.SHY -> MascotArtworkView.Pose.Waving
        CharacterActionPolicy.Action.GOODBYE -> MascotArtworkView.Pose.Waving
        CharacterActionPolicy.Action.SUCCESS -> MascotArtworkView.Pose.Waving
        CharacterActionPolicy.Action.CONFUSED -> MascotArtworkView.Pose.Blink
        CharacterActionPolicy.Action.PUZZLED -> MascotArtworkView.Pose.Blink
        CharacterActionPolicy.Action.FOCUSED -> MascotArtworkView.Pose.Standing
        CharacterActionPolicy.Action.SURPRISED -> MascotArtworkView.Pose.Standing
        CharacterActionPolicy.Action.ANGRY -> MascotArtworkView.Pose.Standing
        CharacterActionPolicy.Action.WARNING -> MascotArtworkView.Pose.Standing
    }

    private fun time(minute:Int)=String.format(Locale.ROOT,"%02d:%02d",minute/60,minute%60)
    private fun preview(context:Context,current:()->Boolean) {
        val poses=MascotArtworkView.Pose.entries
        val names=arrayOf(
            context.getString(R.string.i18n_theme_pose_standing),
            context.getString(R.string.i18n_theme_pose_waving),
            context.getString(R.string.i18n_theme_pose_typing),
            context.getString(R.string.i18n_theme_pose_writing),
            context.getString(R.string.i18n_theme_pose_reading_translation),
            context.getString(R.string.i18n_theme_pose_headphones),
            context.getString(R.string.i18n_theme_pose_sleeping),
            context.getString(R.string.i18n_theme_pose_blink)
        )
        org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(context.getString(R.string.i18n_theme_title_preview_poses))
            .setItems(names){_,index ->if(current()) {
                val density=context.resources.displayMetrics.density
                val art=MascotArtworkView(context).apply {pose=poses[index];hideWhenOriginal=true}
                val root=LinearLayout(context).apply {
                    orientation=LinearLayout.VERTICAL
                    setPadding((24*density).toInt(),0,(24*density).toInt(),(16*density).toInt())
                    addView(art,LinearLayout.LayoutParams(-1,(220*density).toInt()))
                    addView(TextView(context).apply {text=context.getString(R.string.i18n_theme_message_preview_poses)})
                }
                org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setTitle(names[index]).setView(root).setPositiveButton(context.getString(R.string.i18n_theme_common_close),null).show()
            }}.setNegativeButton(context.getString(R.string.i18n_theme_common_cancel),null).show()
    }
}
