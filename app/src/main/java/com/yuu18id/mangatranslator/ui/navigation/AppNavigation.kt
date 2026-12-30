package com.yuu18id.mangatranslator.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.batch.BatchScreen
import com.yuu18id.mangatranslator.ui.gallery.GalleryScreen
import com.yuu18id.mangatranslator.ui.home.HomeScreen
import com.yuu18id.mangatranslator.ui.reader.ReaderScreen
import com.yuu18id.mangatranslator.ui.settings.SettingsScreen
import com.yuu18id.mangatranslator.ui.theme.TopLevelNavChrome
import com.yuu18id.mangatranslator.ui.theme.resolveTopLevelNavChrome
import com.yuu18id.mangatranslator.ui.translate.TranslateScreen
import kotlin.math.roundToInt

sealed class Screen(val route: String) {
    object Home : Screen("home")
    object Translate : Screen("translate?imageUri={imageUri}") {
        fun createRoute(imageUri: String?): String {
            if (imageUri.isNullOrBlank()) return "translate"
            val encoded = encodeRouteQueryParam(imageUri)
            return "translate?imageUri=$encoded"
        }

        /**
         * RFC-3986 percent-encoding for AndroidX Navigation query arguments.
         * Uses `%20` (never `+`) and encodes `%`, `+`, `?`, `&`, `#`, `/` so AndroidX Navigation's
         * single automatic `Uri.decode(...)` round-trips SAF `content://` and file URIs losslessly.
         */
        internal fun encodeRouteQueryParam(value: String): String {
            val bytes = value.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                val isUnreserved = (c in 'A'.code..'Z'.code) ||
                    (c in 'a'.code..'z'.code) ||
                    (c in '0'.code..'9'.code) ||
                    c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
                if (isUnreserved) {
                    sb.append(c.toChar())
                } else {
                    sb.append('%')
                    sb.append(HEX_DIGITS[c ushr 4])
                    sb.append(HEX_DIGITS[c and 0x0F])
                }
            }
            return sb.toString()
        }

        private val HEX_DIGITS = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F'
        )
    }
    object Batch : Screen("batch")
    object Reader : Screen("reader/{translationId}?initialPage={initialPage}&returnToGallery={returnToGallery}") {
        fun createRoute(
            translationId: String,
            initialPage: Int = 0,
            returnToGallery: Boolean = false
        ): String {
            val params = buildList {
                if (initialPage > 0) add("initialPage=$initialPage")
                if (returnToGallery) add("returnToGallery=true")
            }
            return if (params.isEmpty()) {
                "reader/$translationId"
            } else {
                "reader/$translationId?${params.joinToString("&")}"
            }
        }
    }
    object Gallery : Screen("gallery")
    object Settings : Screen("settings?provider={provider}") {
        fun createRoute(provider: TranslatorType? = null): String {
            return if (provider == null) "settings" else "settings?provider=${provider.name}"
        }
    }
}

private fun navigateToChapterReaderReturningToGallery(
    navController: androidx.navigation.NavHostController,
    ids: List<Long>,
    initialPageIndex: Int = 0
) {
    if (ids.isEmpty()) return
    navController.navigate(
        Screen.Reader.createRoute(
            translationId = ids.joinToString(","),
            initialPage = initialPageIndex,
            returnToGallery = true
        )
    ) {
        popUpTo(navController.graph.findStartDestination().id) {
            saveState = false
        }
        launchSingleTop = true
    }
}

@Composable
fun AppNavigation(
    initialImageUri: android.net.Uri? = null,
    initialShareToken: Long = 0L,
    initialBatchShareToken: Long = 0L,
    initialReaderIds: List<Long> = emptyList(),
    initialReaderToken: Long = 0L
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val isTopLevelDestination = currentRoute in listOf(
        Screen.Home.route,
        Screen.Gallery.route
    )

    val startDestination = Screen.Home.route

    androidx.compose.runtime.LaunchedEffect(initialImageUri, initialShareToken) {
        if (initialImageUri != null && initialShareToken > 0L) {
            navController.navigate(Screen.Translate.createRoute(initialImageUri.toString())) {
                launchSingleTop = true
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(initialBatchShareToken) {
        if (initialBatchShareToken > 0L) {
            navController.navigate(Screen.Batch.route) {
                launchSingleTop = true
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(initialReaderIds, initialReaderToken) {
        if (initialReaderIds.isNotEmpty() && initialReaderToken > 0L) {
            navigateToChapterReaderReturningToGallery(navController, initialReaderIds, initialPageIndex = 0)
        }
    }

    val navigateToHome: () -> Unit = {
        if (currentRoute != Screen.Home.route) {
            val popped = navController.popBackStack(
                route = Screen.Home.route,
                inclusive = false,
                saveState = false
            )
            if (!popped) {
                navController.navigate(Screen.Home.route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        inclusive = false
                    }
                    launchSingleTop = true
                }
            }
        }
    }

    val navigateToGallery: () -> Unit = {
        if (currentRoute != Screen.Gallery.route) {
            navController.navigate(Screen.Gallery.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = false
                }
                launchSingleTop = true
            }
        }
    }

    val navigateToSettings: (TranslatorType?) -> Unit = { provider ->
        navController.navigate(Screen.Settings.createRoute(provider)) {
            launchSingleTop = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val navChrome = resolveTopLevelNavChrome(
            widthDp = maxWidth.value.roundToInt(),
            heightDp = maxHeight.value.roundToInt()
        )

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (isTopLevelDestination && navChrome == TopLevelNavChrome.BOTTOM_BAR) {
                    val navBarItemColors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 0.dp
                    ) {
                        NavigationBarItem(
                            icon = { Icon(Icons.Default.Translate, contentDescription = stringResource(com.yuu18id.mangatranslator.R.string.nav_translate)) },
                            label = { Text(stringResource(com.yuu18id.mangatranslator.R.string.nav_translate)) },
                            selected = currentRoute == Screen.Home.route,
                            onClick = navigateToHome,
                            colors = navBarItemColors
                        )
                        NavigationBarItem(
                            icon = { Icon(Icons.Default.PhotoLibrary, contentDescription = stringResource(com.yuu18id.mangatranslator.R.string.nav_gallery)) },
                            label = { Text(stringResource(com.yuu18id.mangatranslator.R.string.nav_gallery)) },
                            selected = currentRoute == Screen.Gallery.route,
                            onClick = navigateToGallery,
                            colors = navBarItemColors
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize()) {
                if (isTopLevelDestination && navChrome == TopLevelNavChrome.NAVIGATION_RAIL) {
                    val navRailItemColors = NavigationRailItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    NavigationRail(
                        windowInsets = WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Vertical + WindowInsetsSides.Start
                        ),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Spacer(modifier = Modifier.height(12.dp))
                        NavigationRailItem(
                            icon = { Icon(Icons.Default.Translate, contentDescription = stringResource(com.yuu18id.mangatranslator.R.string.nav_translate)) },
                            label = { Text(stringResource(com.yuu18id.mangatranslator.R.string.nav_translate)) },
                            selected = currentRoute == Screen.Home.route,
                            onClick = navigateToHome,
                            colors = navRailItemColors
                        )
                        NavigationRailItem(
                            icon = { Icon(Icons.Default.PhotoLibrary, contentDescription = stringResource(com.yuu18id.mangatranslator.R.string.nav_gallery)) },
                            label = { Text(stringResource(com.yuu18id.mangatranslator.R.string.nav_gallery)) },
                            selected = currentRoute == Screen.Gallery.route,
                            onClick = navigateToGallery,
                            colors = navRailItemColors
                        )
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }

                NavHost(
                    navController = navController,
                    startDestination = startDestination,
                    enterTransition = {
                        slideIntoContainer(
                            AnimatedContentTransitionScope.SlideDirection.Start,
                            animationSpec = tween(280)
                        ) + fadeIn(animationSpec = tween(280))
                    },
                    exitTransition = {
                        slideOutOfContainer(
                            AnimatedContentTransitionScope.SlideDirection.Start,
                            animationSpec = tween(280)
                        ) + fadeOut(animationSpec = tween(280))
                    },
                    popEnterTransition = {
                        slideIntoContainer(
                            AnimatedContentTransitionScope.SlideDirection.End,
                            animationSpec = tween(280)
                        ) + fadeIn(animationSpec = tween(280))
                    },
                    popExitTransition = {
                        slideOutOfContainer(
                            AnimatedContentTransitionScope.SlideDirection.End,
                            animationSpec = tween(280)
                        ) + fadeOut(animationSpec = tween(280))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(bottom = innerPadding.calculateBottomPadding())
                        .then(
                            when {
                                isTopLevelDestination && navChrome == TopLevelNavChrome.NAVIGATION_RAIL -> {
                                    Modifier.consumeWindowInsets(
                                        WindowInsets.safeDrawing.only(WindowInsetsSides.Start)
                                    )
                                }
                                isTopLevelDestination && navChrome == TopLevelNavChrome.BOTTOM_BAR -> {
                                    Modifier.consumeWindowInsets(innerPadding)
                                }
                                else -> Modifier
                            }
                        )
                ) {
                    composable(Screen.Home.route) {
                        HomeScreen(
                            onNavigateToTranslate = { uri -> navController.navigate(Screen.Translate.createRoute(uri)) },
                            onNavigateToBatch = { navController.navigate(Screen.Batch.route) },
                            onNavigateToGallery = navigateToGallery,
                            onNavigateToSettings = navigateToSettings,
                            onNavigateToReader = { id -> navController.navigate(Screen.Reader.createRoute(id)) }
                        )
                    }
                    composable(
                        route = Screen.Translate.route,
                        arguments = listOf(navArgument("imageUri") { type = NavType.StringType; nullable = true; defaultValue = null })
                    ) { backStackEntry ->
                        // AndroidX Navigation already percent-decodes NavType.StringType arguments once.
                        val imageUri = backStackEntry.arguments?.getString("imageUri")?.takeIf { it.isNotBlank() }
                        TranslateScreen(
                            imageUri = imageUri,
                            onNavigateBack = { navController.popBackStack() },
                            onNavigateToSettings = navigateToSettings
                        )
                    }
                    composable(Screen.Batch.route) {
                        BatchScreen(
                            onNavigateBack = { navController.popBackStack() },
                            onNavigateToSettings = navigateToSettings,
                            onOpenChapterReader = { ids, initialPageIndex, replaceWithGallery ->
                                if (replaceWithGallery) {
                                    navigateToChapterReaderReturningToGallery(navController, ids, initialPageIndex)
                                } else {
                                    navController.navigate(
                                        Screen.Reader.createRoute(ids.joinToString(","), initialPageIndex)
                                    )
                                }
                            }
                        )
                    }
                    composable(
                        route = Screen.Reader.route,
                        arguments = listOf(
                            navArgument("translationId") { type = NavType.StringType },
                            navArgument("initialPage") { type = NavType.IntType; defaultValue = 0 },
                            navArgument("returnToGallery") { type = NavType.BoolType; defaultValue = false }
                        )
                    ) { backStackEntry ->
                        val returnToGallery = backStackEntry.arguments?.getBoolean("returnToGallery") ?: false
                        ReaderScreen(
                            returnToGallery = returnToGallery,
                            onNavigateBack = {
                                if (returnToGallery) {
                                    navController.navigate(Screen.Gallery.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = false
                                        }
                                        launchSingleTop = true
                                    }
                                } else {
                                    navController.popBackStack()
                                }
                            },
                            onNavigateToTranslate = { uri -> navController.navigate(Screen.Translate.createRoute(uri)) }
                        )
                    }
                    composable(Screen.Gallery.route) {
                        GalleryScreen(
                            onNavigateBack = null,
                            onNavigateToHome = navigateToHome,
                            onNavigateToReader = { id -> navController.navigate(Screen.Reader.createRoute(id)) },
                            onNavigateToTranslate = { uri -> navController.navigate(Screen.Translate.createRoute(uri)) },
                            onNavigateToSettings = { navigateToSettings(null) }
                        )
                    }
                    composable(
                        route = Screen.Settings.route,
                        arguments = listOf(
                            navArgument("provider") {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            }
                        )
                    ) { backStackEntry ->
                        val providerArg = backStackEntry.arguments?.getString("provider")
                        val initialProvider = providerArg?.let {
                            runCatching { TranslatorType.valueOf(it) }.getOrNull()
                        }
                        SettingsScreen(
                            initialFocusedProvider = initialProvider,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
