package com.brainpad.app.data.network

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse

class NoteApiService(private val client: HttpClient) {

    suspend fun search(
        query: String,
        sort: String,
        cursor: String? = null,
        limit: Int = 20
    ): HttpResponse = client.get("notes") {
        parameter("q", query)
        parameter("sort", sort)
        parameter("cursor", cursor)
        parameter("limit", limit)
    }

    suspend fun getById(id: String): HttpResponse =
        client.get("notes/$id")

    suspend fun create(body: CreateNoteDto): HttpResponse =
        client.post("notes") {
            setBody(body)
        }

    suspend fun update(id: String, body: UpdateNoteDto): HttpResponse =
        client.put("notes/$id") {
            setBody(body)
        }
}