package com.sza.streamsplayer.core.di

import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/** S0130 (the donor's S3919): the main-thread dispatcher a Media3 controller has to be driven from. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MainDispatcher
