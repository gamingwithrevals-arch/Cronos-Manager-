                composable(Routes.Home) {
                    DashboardScreen(
                        onOpenBrowse = { category, folder ->
                            BrowseRequests.pending = BrowseRequest(category, folder)
                            nav.navigate(Routes.Files) {
                                popUpTo(Routes.Home) { inclusive = false }
                                launchSingleTop = true
                            }
                        },
                        onOpenSearch = {
                            BrowseRequests.pending = BrowseRequest(focusSearch = true)
                            nav.navigate(Routes.Files) {
                                popUpTo(Routes.Home) { inclusive = false }
                                launchSingleTop = true
                            }
                        },
                        onOpenExtract = { nav.navigate(Routes.browser(BrowserMode.Archive)) },
                        onOpenBackupApps = { showApps = true },
                        onOpenLan = { nav.navigate(Routes.Lan) },
                    )
                }
