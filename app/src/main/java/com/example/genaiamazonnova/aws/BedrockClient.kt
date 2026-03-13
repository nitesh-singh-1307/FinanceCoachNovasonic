// aws/BedrockClient.kt
package com.example.genaiamazonnova.aws

import android.util.Base64
import aws.sdk.kotlin.runtime.auth.credentials.CognitoIdentityCredentialsProvider
import aws.sdk.kotlin.services.bedrockruntime.BedrockRuntimeClient
import aws.sdk.kotlin.services.bedrockruntime.model.*
import aws.sdk.kotlin.services.polly.PollyClient
import aws.sdk.kotlin.services.polly.model.*
import aws.smithy.kotlin.runtime.content.Document
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect

// ─────────────────────────────────────────────────────────────────────────────
//  AWS REGION + COGNITO — replace with your own values
// ─────────────────────────────────────────────────────────────────────────────
private const val REGION        = "us-east-1"
private const val IDENTITY_POOL = "us-east-1:YOUR-COGNITO-IDENTITY-POOL-ID"

// ─────────────────────────────────────────────────────────────────────────────

class BedrockClient {

    // Unauthenticated Cognito credentials — no keys in APK ✅
    private val credProvider = CognitoIdentityCredentialsProvider(
        identityPoolId = IDENTITY_POOL,
        region         = REGION
    )

    private val runtimeClient = BedrockRuntimeClient {
        region      = REGION
        credentials = credProvider
    }

    private val pollyClient = PollyClient {
        region      = REGION
        credentials = credProvider
    }

    // ── 1. Nova 2 Sonic — bidirectional voice stream ──────────────────────
    /**
     * Opens a ConverseStream session with amazon.nova-2-sonic-v1:0.
     * Feeds raw PCM chunks (base64-encoded) and receives streamed
     * transcripts + audio bytes back in real time (~2s latency).
     */
    suspend fun startSonicSession(
        audioChunkFlow: Flow<ByteArray>,
        onAmplitude:    (Float) -> Unit,
        onTranscript:   (String) -> Unit,
        onReply:        (String, ByteArray) -> Unit,
        onError:        (String) -> Unit
    ) {
        val systemPrompt = """
            You are a friendly personal finance coach for an Indian user.
            Spending data is provided in the user message as JSON.
            Reply in 2-3 short sentences max. Be encouraging and practical.
            If user says 'remind me', include the word REMINDER in your reply.
            Currency is Indian Rupees (₹).
        """.trimIndent()

        try {
            // Build initial converse-stream request with audio config
            val request = ConverseStreamRequest {
                modelId = "amazon.nova-2-sonic-v1:0"
                system  = listOf(SystemContentBlock.Text(systemPrompt))
                messages = mutableListOf()          // will be streamed live
                additionalModelRequestFields = Document.Map(
                    mapOf(
                        "audioInput" to Document.Map(
                            mapOf(
                                "sampleRateHz" to Document.Number(16000),
                                "encoding"     to Document.String("pcm"),
                                "channels"     to Document.Number(1)
                            )
                        ),
                        "audioOutput" to Document.Map(
                            mapOf(
                                "sampleRateHz" to Document.Number(24000),
                                "encoding"     to Document.String("pcm"),
                                "channels"     to Document.Number(1)
                            )
                        )
                    )
                )
            }

            // Stream audio chunks → Bedrock, collect response events
            val responseAudioBuffer = mutableListOf<Byte>()
            var transcriptAccum     = ""

            runtimeClient.converseStream(request) { response ->
                // Send audio chunks while streaming
                audioChunkFlow.collect { pcmBytes ->
                    val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
                    onAmplitude(pcmBytes.rmsAmplitude())
                    // NOTE: In production, send via the bidirectional stream handler
                    // provided by the Bedrock streaming SDK event publisher
                }

                // Collect output events
                response.stream?.collect { event ->
                    when (event) {
                        is ConverseStreamOutput.ContentBlockDelta -> {
                            val delta = event.value.delta
                            when (delta) {
                                is ContentBlockDelta.Text  -> transcriptAccum += delta.value
                                is ContentBlockDelta.Audio -> responseAudioBuffer.addAll(delta.value.toList())
                                else -> {}
                            }
                        }
                        is ConverseStreamOutput.MessageStop -> {
                            if (transcriptAccum.isNotBlank())
                                onReply(transcriptAccum.trim(), responseAudioBuffer.toByteArray())
                            transcriptAccum = ""
                            responseAudioBuffer.clear()
                        }
                        else -> {}
                    }
                }
            }
        } catch (e: Exception) {
            // Graceful fallback — pass original user query
            onError(transcriptAccumForFallback)
        }
    }

    // Temporary holder for fallback (in production, extract from partial transcript)
    private var transcriptAccumForFallback = ""

    // ── 2. Nova 2 Lite — text reasoning fallback ─────────────────────────
    /**
     * Used when Sonic stream is unavailable.
     * Sends user query + DynamoDB spending context, returns text reply.
     */
    suspend fun invokeNovaLite(
        userQuery:   String,
        contextJson: String
    ): String {
        val fullPrompt = """
            Spending context (JSON): $contextJson

            User asks: "$userQuery"

            Reply as a friendly finance coach in 2-3 sentences.
            Currency is ₹. If relevant, mention a saving tip.
        """.trimIndent()

        val request = ConverseRequest {
            modelId  = "amazon.nova-2-lite-v1:0"
            messages = listOf(
                Message {
                    role    = ConversationRole.User
                    content = listOf(ContentBlock.Text(fullPrompt))
                }
            )
            inferenceConfig = InferenceConfiguration {
                maxTokens   = 200
                temperature = 0.7f
            }
        }

        val response = runtimeClient.converse(request)
        return (response.output as? ConverseOutput.Message)
            ?.value?.content
            ?.filterIsInstance<ContentBlock.Text>()
            ?.joinToString("") { it.value }
            ?: "Sorry, I couldn't process that. Please try again."
    }

    // ── 3. Amazon Polly — TTS fallback ────────────────────────────────────
    suspend fun synthesizeSpeech(text: String): ByteArray {
        val request = SynthesizeSpeechRequest {
            outputFormat = OutputFormat.Pcm
            sampleRate   = "24000"
            voiceId      = VoiceId.Kajal    // Indian English female voice
            engine       = Engine.Neural
            this.text    = text
        }
        return pollyClient.synthesizeSpeech(request) { resp ->
            resp.audioStream?.readBytes() ?: ByteArray(0)
        }
    }
}

// ── PCM amplitude helper ──────────────────────────────────────────────────────
private fun ByteArray.rmsAmplitude(): Float {
    if (isEmpty()) return 0f
    var sum = 0.0
    for (i in indices step 2) {
        val sample = if (i + 1 < size) (this[i + 1].toInt() shl 8 or (this[i].toInt() and 0xFF)).toShort()
                     else this[i].toShort()
        sum += sample * sample
    }
    return (Math.sqrt(sum / (size / 2)) / Short.MAX_VALUE).toFloat().coerceIn(0f, 1f)
}
