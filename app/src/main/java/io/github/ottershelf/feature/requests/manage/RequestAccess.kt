package io.github.ottershelf.feature.requests.manage

import io.github.ottershelf.core.model.AuthUser
import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.RequestStatus
import io.github.ottershelf.core.session.AuthState

/**
 * What the account may do to a request, by its permissions and part in it: the web's rules
 * (client/src/features/book-requests/requestActions.ts), which mirror the server's own.
 */
data class RequestAccess(val meId: Long? = null, val canManage: Boolean = false, val canSelfFulfil: Boolean = false) {

    /**
     * The routes the account fulfils requests through: a moderator's, or a self-fulfiller's (the
     * same shapes, without approving, rejecting, closing, deleting and removing downloads).
     */
    val base: String get() = if (canManage) ADMIN else SELF_FULFIL

    private fun drives(r: BookRequestItem) = meId != null && (r.fulfillerUserId ?: r.userId) == meId
    private fun owns(r: BookRequestItem) = meId != null && r.userId == meId

    fun canFulfil(r: BookRequestItem) = canManage || (canSelfFulfil && drives(r))
    fun canDecide(r: BookRequestItem) = canManage && r.status == "pending"
    fun canPickRelease(r: BookRequestItem) = canFulfil(r) && r.status in GRABBABLE
    fun canReview(r: BookRequestItem) = canFulfil(r) && r.status == "needs_review"
    fun canClose(r: BookRequestItem) = canManage && RequestStatus.isCancellable(r.status)
    fun canCancel(r: BookRequestItem) =
        (owns(r) || canManage || (canSelfFulfil && drives(r))) && RequestStatus.isCancellable(r.status)
    fun canCancelDownload(r: BookRequestItem) = canCancel(r) && r.download?.moving == true
    fun canDismiss(r: BookRequestItem) = RequestStatus.isSettled(r.status)
    fun canDelete(r: BookRequestItem) = canManage && RequestStatus.isSettled(r.status)
    fun canLeave(r: BookRequestItem) =
        meId != null && !owns(r) && !drives(r) && r.subscribers.any { it.userId == meId }

    /** Whether stopping the request also stops a transfer. */
    fun stopsTransfer(r: BookRequestItem) =
        r.download?.let { it.alwaysDeletesRemote || it.status in IN_FLIGHT } == true

    companion object {
        const val ADMIN = "admin/book-requests"
        const val SELF_FULFIL = "book-request-fulfilment"
        private val GRABBABLE = setOf("approved", "searching", "failed")
        private val IN_FLIGHT = setOf("queued", "downloading", "completed", "importing")

        /** Managing and self-fulfilling both need plain access to requests too. */
        fun of(user: AuthUser?): RequestAccess {
            val access = user?.can(AuthState.BOOK_REQUEST_ACCESS) == true
            return RequestAccess(
                meId = user?.id,
                canManage = access && user?.can(AuthState.MANAGE_BOOK_REQUESTS) == true,
                canSelfFulfil = access && user?.can(AuthState.BOOK_REQUEST_SELF_FULFILL) == true,
            )
        }
    }
}
