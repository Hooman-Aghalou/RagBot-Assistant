package org.ragbot.replica.bridge

import org.ragbot.replica.EdgeKind
import org.ragbot.replica.FormField
import org.ragbot.replica.ProfileForms
import org.ragbot.replica.ReplicaGraph
import org.ragbot.replica.ReplicaProfile

/*
 * Rule 4 in code: decides what the executor may touch.
 * Called by Actions before every tap and every typed value, and by Executor before a command runs.
 * Taps use exported edges and ordinary form pickers. Masked mock inputs allow typing only.
 * The user-only list takes precedence over every operation.
 */
internal object Policy {
    private val exportedTags =
        ReplicaGraph.edges
            .filter { it.kind == EdgeKind.REAL || it.kind == EdgeKind.DEMO }
            .flatMap { it.action.split(" > ") }
            .toSet()

    private val forms = ReplicaProfile.forms.associateBy { it.id }

    /** A row or choice key: plain characters, so it cannot name another step or tag. */
    private val safeKey = Regex("[\\p{L}\\p{N}_-]+")

    /** True when [tag] fits [pattern], where * stands for a row key. */
    fun matches(pattern: String, tag: String) =
        pattern.split("*").joinToString(".*") { Regex.escape(it) }.toRegex().matches(tag)

    /** A form wildcard is the current row position and its stable draft ID. */
    private fun fieldMatches(pattern: String, tag: String): Boolean {
        val regex = pattern.split("*").joinToString("[0-9]+-[0-9]+") { Regex.escape(it) }
        return Regex(regex).matches(tag)
    }

    /** True when [tag] is on the profile's list of actions only the user may perform. */
    fun isUserOnly(tag: String) = ReplicaProfile.userOnlyActions.any { matches(it, tag) }

    /** True when [key] is one plain word, so it can only ever name a row or an option. */
    fun isSafeKey(key: String) = safeKey.matches(key)

    /** The fillable field [ref] of [form], or null when it is unknown or only the user's. */
    fun fillable(form: String, ref: String, inDialog: Boolean = false): FormField? {
        val fields = if (inDialog) ProfileForms.dialogFields + forms[form]?.fields.orEmpty()
            else forms[form]?.fields.orEmpty()
        return fields.firstOrNull { fieldMatches(it.ref, ref) }?.takeUnless { it.secret || isUserOnly(ref) }
    }

    /** May the executor tap [tag] on [screen]? Only named controls, and never a user-only one. */
    fun mayTap(tag: String, screen: String): Boolean {
        if (isUserOnly(tag)) return false
        return exportedTags.any { matches(it, tag) } || opensField(tag, screen) || isTab(tag)
    }

    /** True for one of the app's tabs that keep options on another tab ([TABS]). */
    private fun isTab(tag: String) = TABS.values.any { tag.startsWith(it) }

    /** True for a field's own control: its picker, or one of its options. */
    private fun opensField(tag: String, screen: String): Boolean {
        val fields = forms[screen]?.fields.orEmpty().filterNot { it.secret || it.mockInput }
        return fields.any { field ->
            if ("*" in field.ref) {
                field.type == "choice" && (
                    fieldMatches(field.ref, tag) ||
                        (tag.substringAfterLast("-").matches(Regex("[0-9]+")) &&
                            fieldMatches(field.ref, tag.substringBeforeLast("-")))
                )
            } else {
                tag == field.ref ||
                    tag == "${field.ref}-picker" ||
                    matches("${field.ref}-*", tag)
            }
        }
    }

}
