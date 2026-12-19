package com.nexa.chat.backend.messaging;

@org.springframework.context.annotation.Configuration(proxyBeanMethods=false)
@org.springframework.context.annotation.Profile("direct-disposable-test & !serving-candidate & !production & !prod")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="nexa.premium.lab.enabled",havingValue="true")
@org.springframework.scheduling.annotation.EnableScheduling
class LabSchedule {}
