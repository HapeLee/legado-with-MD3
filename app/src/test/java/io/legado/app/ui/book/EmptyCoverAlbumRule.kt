package io.legado.app.ui.book

import io.legado.app.domain.gateway.CoverAlbumGateway
import io.legado.app.domain.model.CoverAlbum
import io.legado.app.domain.model.CoverAlbumSelection
import io.legado.app.domain.usecase.CoverAlbumUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.rules.ExternalResource
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.lang.reflect.Proxy

// Render the built-in fallback cover without opening an album or a preferences store.
class EmptyCoverAlbumRule : ExternalResource() {
    override fun before() {
        val gateway = Proxy.newProxyInstance(
            CoverAlbumGateway::class.java.classLoader, arrayOf(CoverAlbumGateway::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getAlbums" -> MutableStateFlow(emptyList<CoverAlbum>())
                "getSelection" -> MutableStateFlow(CoverAlbumSelection())
                "selectedImagePaths" -> emptyList<String>()
                else -> error("Unexpected cover operation: $method")
            }
        } as CoverAlbumGateway
        startKoin { modules(module { single { CoverAlbumUseCase(gateway) } }) }
    }

    override fun after() = stopKoin()
}
