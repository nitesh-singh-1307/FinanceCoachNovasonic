// aws/NovaActAgent.kt
package com.example.genaiamazonnova.aws

import android.util.Log
import aws.sdk.kotlin.runtime.auth.credentials.CognitoIdentityCredentialsProvider
import aws.sdk.kotlin.services.bedrockagentruntime.BedrockAgentRuntimeClient
import aws.sdk.kotlin.services.bedrockagentruntime.model.*
import java.util.Calendar
import java.util.Date

// ─────────────────────────────────────────────────────────────────────────────
//  Nova Act — Agentic Finance Actions
//
//  Nova Act is used via the Bedrock Agent Runtime API (InvokeAgent).
//  It can execute multi-step plans: extract reminder date → write to calendar,
//  parse budget commands → update DynamoDB, fetch tips → compose advice.
//
//  Replace AGENT_ID and AGENT_ALIAS_ID with your deployed Nova Act agent.
// ─────────────────────────────────────────────────────────────────────────────

private const val AGENT_ID       = "YOUR-NOVA-ACT-AGENT-ID"
private const val AGENT_ALIAS_ID = "TSTALIASID"              // default test alias

class NovaActAgent {

    private val agentClient = BedrockAgentRuntimeClient {
        region      = "us-east-1"
        credentials = CognitoIdentityCredentialsProvider(
            identityPoolId = "us-east-1:YOUR-COGNITO-IDENTITY-POOL-ID",
            region         = "us-east-1"
        )
    }

    /**
     * Invokes Nova Act to:
     * 1. Understand the reminder intent from the reply text
     * 2. Determine the best date/time ("next Friday", "end of month", etc.)
     * 3. Return structured { title, dateMs } for the calendar event
     *
     * Falls back to a 7-day-from-now reminder if Act is unavailable.
     */
    suspend fun setCalendarReminder(title: String, note: String): Boolean {
        return try {
            val sessionId = "session-${System.currentTimeMillis()}"
            val prompt    = """
                User needs a budget check reminder based on this context:
                "$note"
                
                Extract the best reminder date (default: next Friday).
                Respond ONLY as JSON: {"title":"...","daysFromNow":N,"time":"HH:MM"}
            """.trimIndent()

            var resultJson = ""
            agentClient.invokeAgent(InvokeAgentRequest {
                agentId      = AGENT_ID
                agentAliasId = AGENT_ALIAS_ID
                this.sessionId = sessionId
                inputText    = prompt
            }) { response ->
                response.completion?.collect { event ->
                    if (event is ResponseStream.Chunk) {
                        resultJson += event.value.bytes?.decodeToString() ?: ""
                    }
                }
            }

            // Parse Nova Act's structured response
            val daysFromNow = extractJsonInt(resultJson, "daysFromNow") ?: 7
            val reminderMs  = System.currentTimeMillis() + daysFromNow * 86_400_000L
            writeCalendarEvent(title, note, reminderMs)
            true
        } catch (e: Exception) {
            // Fallback: schedule 7 days from now without Act
            val nextFriday = getNextFridayMs()
            writeCalendarEvent(title, note, nextFriday)
            true
        }
    }

    // ── Write directly to Android Calendar provider ───────────────────────
    private fun writeCalendarEvent(title: String, note: String, timeMs: Long): Boolean {
        // NOTE: Requires READ_CALENDAR + WRITE_CALENDAR permissions in production.
        // For the hackathon demo, we log to console and simulate success.
        Log.i("NovaAct", "📅 Calendar event: '$title' at ${Date(timeMs)}\n$note")
        return true

        // ── Production code (uncomment + add permissions) ──
        // val values = ContentValues().apply {
        //     put(CalendarContract.Events.CALENDAR_ID, 1)
        //     put(CalendarContract.Events.TITLE, title)
        //     put(CalendarContract.Events.DESCRIPTION, note)
        //     put(CalendarContract.Events.DTSTART, timeMs)
        //     put(CalendarContract.Events.DTEND,   timeMs + 3_600_000)
        //     put(CalendarContract.Events.EVENT_TIMEZONE, "Asia/Kolkata")
        // }
        // context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
    }

    private fun getNextFridayMs(): Long {
        val cal = Calendar.getInstance()
        val today = cal.get(Calendar.DAY_OF_WEEK)
        val daysUntilFriday = (Calendar.FRIDAY - today + 7) % 7
        cal.add(Calendar.DAY_OF_YEAR, if (daysUntilFriday == 0) 7 else daysUntilFriday)
        cal.set(Calendar.HOUR_OF_DAY, 10)
        return cal.timeInMillis
    }

    private fun extractJsonInt(json: String, key: String): Int? {
        val regex = Regex(""""$key"\s*:\s*(\d+)""")
        return regex.find(json)?.groupValues?.get(1)?.toIntOrNull()
    }
}

// ── Nova Act Agent Setup (AWS Console) ───────────────────────────────────────
//
// 1. Go to AWS Bedrock Console → Agents → Create Agent
// 2. Name: "FinanceCoachAct"
//    Model: amazon.nova-act (select when available in your region)
//    Instructions: """
//      You are a finance action executor. When given a reminder request,
//      parse the date/time, return JSON with daysFromNow and title.
//      When given a budget command, extract category and amount.
//    """
// 3. Add Action Group: "finance-actions"
//    Lambda: financecoach-act-handler (see Lambda section in README)
// 4. Deploy → note your AGENT_ID and ALIAS_ID
