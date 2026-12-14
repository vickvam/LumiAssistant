package com.vickvam.lumi.core

import com.vickvam.lumi.core.GitPolicy.Decision.*

object GitPolicyTest {
    @JvmStatic fun main(args: Array<String>) {
        readOnly()
        approval()
        auto()
        boundaries()
    }
    private fun assertEquals(expected: GitPolicy.Decision, actual: GitPolicy.Decision) = check(expected == actual)
    private fun assertTrue(actual: Boolean) = check(actual)
    private fun assertFalse(actual: Boolean) = check(!actual)
    private fun checkOp(op: String, mode: String = "auto", branch: String = "lumi/task",
                        file: String = "app/Main.kt", delete: Boolean = false, default: String = "main") =
        GitPolicy.decide(mode, op, branch, default, listOf(file), delete)

    fun readOnly() {
        for (op in listOf("push","release","comment","merge","branch","dispatch","review","rerun","upload","revert"))
            assertEquals(DENY, checkOp(op, "read"))
        assertEquals(ALLOW, checkOp("read","read"))
        assertEquals(ASK, checkOp("download","read"))
    }
    fun approval() {
        for (op in listOf("push","release","review","branch","edit_issue","dispatch","create_pr"))
            assertEquals(ASK, checkOp(op,"ask"))
        assertEquals(DENY,checkOp("force_push"))
        assertEquals(DENY,checkOp("delete_repo"))
        assertEquals(DENY,checkOp("push","unknown"))
    }
    fun auto() {
        assertEquals(ALLOW, checkOp("push"))
        assertEquals(ASK, checkOp("push",branch="main"))
        assertEquals(ASK, checkOp("push",default="lumi/task"))
        assertEquals(ASK, checkOp("push",delete=true))
        assertEquals(ASK, checkOp("push",file=".github/workflows/release.yml"))
        for (op in listOf("merge","release","dispatch","revert","upload","comment")) assertEquals(ASK,checkOp(op))
    }
    fun boundaries() {
        assertTrue(GitPolicy.repo("vickvam/LumiAssistant"))
        assertFalse(GitPolicy.repo("other/repo/extra"))
        assertFalse(GitPolicy.branch("lumi/../main"))
        for (path in listOf("../secret","app/.env","signing.jks","/etc/file","a/.git/config"))
            assertEquals(DENY,checkOp("push",file=path))
    }
}
