package com.fiber.mymeals

import com.fiber.mymeals.data.remote.OpenAIChatRequest
import com.fiber.mymeals.data.remote.OpenAIMessage
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAIChatRequestTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    @Test
    fun testOpenAIChatRequestEncodesModelByDefault() {
        val request = OpenAIChatRequest(
            messages = listOf(OpenAIMessage("user", "Hello"))
        )
        val serialized = json.encodeToString(OpenAIChatRequest.serializer(), request)
        assertTrue("Serialized JSON must contain \"model\": \"gpt-4o\"", serialized.contains("\"model\":\"gpt-4o\"") || serialized.contains("\"model\": \"gpt-4o\""))
    }
}
