package com.liton.cinesync.ui.screens

/** Show an actionable room failure without treating every backend error as lost internet. */
internal fun roomOpenErrorMessage(error: Throwable, code: String, asHost: Boolean): String {
    val detail = generateSequence(error) { it.cause }.take(8)
        .joinToString(" ") { it.message.orEmpty() }.lowercase()
    val action = if (asHost) "Couldn’t create the room." else "Couldn’t join $code."
    return when {
        "permission denied" in detail || "permission_denied" in detail ->
            "$action The room service denied access. Check the Firebase room rules."
        "enable anonymous authentication" in detail || "admin_only_operation" in detail ->
            "Enable Anonymous Authentication in the Firebase Console."
        "belongs to two phones" in detail ->
            "This room already belongs to two phones. Create a new room for a different pair."
        "was not found" in detail ->
            "Room $code was not found. Check the code or create a new room."
        "did not respond" in detail || "timed out" in detail ->
            "$action The room service took too long to respond. Please try again."
        "network" in detail || "offline" in detail || "unable to resolve host" in detail ->
            "$action Couldn’t reach the room service. Try again or switch networks."
        else -> "$action Please try again."
    }
}
