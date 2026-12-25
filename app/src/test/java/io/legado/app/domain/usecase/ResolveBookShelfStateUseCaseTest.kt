package io.legado.app.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

class ResolveBookShelfStateUseCaseTest {
    @Test
    fun `indexed lookup matches individual search for renamed books and alternative sources`() {
        val resolver = ResolveBookShelfStateUseCase()
        val shelf = setOf(
            BookShelfKey("renamed", "author", "source-a"),
            BookShelfKey("book", "author", "source-b"),
            BookShelfKey("offline", "author", null),
        )
        val resolve = resolver.indexed(shelf)
        for (name in listOf("renamed", "book", "offline", "other")) {
            for (url in listOf("source-a", "source-b", "source-c", "")) {
                assertEquals(
                    resolver.execute(name, "author", url, shelf),
                    resolve(name, "author", url),
                )
            }
        }
    }
}
