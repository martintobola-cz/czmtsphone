package cz.mts.phone.adapters

import android.content.Intent
import android.text.TextUtils
import android.view.Menu
import cz.mts.base.dialogs.ConfirmationDialog
import cz.mts.base.extensions.addBlockedNumber
import cz.mts.base.extensions.copyToClipboard
import cz.mts.base.extensions.launchActivityIntent
import cz.mts.base.helpers.KEY_PHONE
import cz.mts.base.helpers.ensureBackgroundThread
import cz.mts.base.views.MyRecyclerView
import cz.mts.phone.R
import cz.mts.phone.activities.SimpleActivity

class ConversationsAdapter(
    activity: SimpleActivity,
    recyclerView: MyRecyclerView,
    onRefresh: () -> Unit,
    itemClick: (Any) -> Unit
) : BaseConversationsAdapter(activity, recyclerView, onRefresh, itemClick) {
    override fun getActionMenuId() = R.menu.cab_empty

    override fun prepareActionMode(menu: Menu) {
        val selectedItems = getSelectedItems()
        val isSingleSelection = isOneItemSelected()
        val selectedConversation = selectedItems.firstOrNull() ?: return
        val isGroupConversation = selectedConversation.isGroupConversation
        val archiveAvailable = false //activity.config.isArchiveAvailable

        menu.apply {
        }
    }

    override fun actionItemPressed(id: Int) {
        val selectedItems = getSelectedItems()
        if (selectedItems.isEmpty()) {
            return
        }

        when (id) {
        }
    }

    private fun askConfirmBlock() {
        val numbers = getSelectedItems().distinctBy { it.phoneNumber }.map { it.phoneNumber }
        val numbersString = TextUtils.join(", ", numbers)
        val question = String.format(
            resources.getString(R.string.block_confirmation),
            numbersString
        )

        ConfirmationDialog(activity, question) {
            blockNumbers()
        }
    }

    private fun blockNumbers() {
        if (selectedKeys.isEmpty()) {
            return
        }

        val numbersToBlock = getSelectedItems()
        val newList = currentConversations().filterNot { c ->
            numbersToBlock.any { it.threadId == c.threadId }
        }

        ensureBackgroundThread {
            numbersToBlock.map { it.phoneNumber }.forEach { number ->
                activity.addBlockedNumber(number)
            }

            activity.runOnUiThread {
                submitConversations(newList)
                finishActMode()
            }
        }
    }

    private fun dialNumber() {
        val conversation = getSelectedItems().firstOrNull() ?: return
        //    activity.dialNumber(conversation.phoneNumber) {
        //        finishActMode()
        //    }
    }

    private fun copyNumberToClipboard() {
        val conversation = getSelectedItems().firstOrNull() ?: return
        activity.copyToClipboard(conversation.phoneNumber)
        finishActMode()
    }

    private fun askConfirmDelete() {
        val itemsCnt = selectedKeys.size
        val items = "XXXX" //resources.getQuantityString(R.plurals.delete_conversations, itemsCnt, itemsCnt)

        val baseString = cz.mts.base.R.string.deletion_confirmation
        val question = String.format(resources.getString(baseString), items)

        ConfirmationDialog(activity, question) {
            ensureBackgroundThread {
                deleteConversations()
            }
        }
    }



    private fun deleteConversations() {
        if (selectedKeys.isEmpty()) {
            return
        }

        val conversationsToRemove = getSelectedItems()
        conversationsToRemove.forEach {
            //        activity.deleteConversation(it.threadId)
            //        activity.notificationManager.cancel(it.threadId.hashCode())
        }

        val newList = try {
            currentConversations().filterNot { c ->
                conversationsToRemove.any { it.threadId == c.threadId }
            }
        } catch (ignored: Exception) {
            currentConversations()
        }

        activity.runOnUiThread {
            if (newList.none { selectedKeys.contains(selectionKeyOf(it)) }) {
                //             refreshConversations()
                finishActMode()
            } else {
                submitConversations(newList)
                if (newList.isEmpty()) {
                    //                 refreshConversations()
                }
            }
        }
    }


    private fun markAsRead() {
        if (selectedKeys.isEmpty()) {
            return
        }

        val conversationsMarkedAsRead = getSelectedItems()
        ensureBackgroundThread {
            conversationsMarkedAsRead.filter { conversation -> !conversation.read }.forEach {
                //    activity.markThreadMessagesRead(it.threadId)
            }

            refreshConversationsAndFinishActMode()
        }
    }

    private fun markAsUnread() {
        if (selectedKeys.isEmpty()) {
            return
        }

        val conversationsMarkedAsUnread = getSelectedItems()
        ensureBackgroundThread {
            conversationsMarkedAsUnread.filter { conversation -> conversation.read }.forEach {
//                activity.markThreadMessagesUnread(it.threadId)
            }

            refreshConversationsAndFinishActMode()
        }
    }

    private fun addNumberToContact() {
        val conversation = getSelectedItems().firstOrNull() ?: return
        Intent().apply {
            action = Intent.ACTION_INSERT_OR_EDIT
            type = "vnd.android.cursor.item/contact"
            putExtra(KEY_PHONE, conversation.phoneNumber)
            activity.launchActivityIntent(this)
        }
    }

    private fun pinConversation(pin: Boolean) {
        val conversations = getSelectedItems()
        if (conversations.isEmpty()) {
            return
        }

        if (pin) {
//            activity.config.addPinnedConversations(conversations)
        } else {
//            activity.config.removePinnedConversations(conversations)
        }

        getSelectedItemPositions().forEach {
            notifyItemChanged(it)
        }
        refreshConversationsAndFinishActMode()
    }



    private fun refreshConversationsAndFinishActMode() {
        activity.runOnUiThread {
//            refreshConversations()
            finishActMode()
        }
    }
}
