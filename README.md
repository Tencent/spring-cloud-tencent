# Spring Cloud Tencent

[![Wiki](https://badgen.net/badge/icon/wiki?icon=wiki&label)](https://github.com/Tencent/spring-cloud-tencent/wiki)
[![Maven Central](https://img.shields.io/maven-central/v/com.tencent.cloud/spring-cloud-tencent?label=Maven%20Central)](https://search.maven.org/search?q=g:com.tencent.cloud%20AND%20a:spring-cloud-tencent)
[![Contributors](https://img.shields.io/github/contributors/Tencent/spring-cloud-tencent)](https://github.com/Tencent/spring-cloud-tencent/graphs/contributors)
[![License](https://img.shields.io/badge/License-BSD%203--Clause-blue.svg)](https://opensource.org/licenses/BSD-3-Clause)

[![Junit Test](https://github.com/Tencent/spring-cloud-tencent/actions/workflows/junit.yml/badge.svg?branch=2024)](https://github.com/Tencent/spring-cloud-tencent/actions/workflows/junit.yml)
[![codecov.io](https://codecov.io/gh/Tencent/spring-cloud-tencent/branch/2024/graph/badge.svg)](https://codecov.io/gh/Tencent/spring-cloud-tencent?branch=2024)

English | [简体中文](./README-zh.md)

README:

- [Introduction](#introduction)
- [How to build](#how-to-build)
- [How to use](#how-to-use)
- [Examples](#examples)

Visit [Wiki](https://github.com/Tencent/spring-cloud-tencent/wiki) to learn more

## Introduction

Spring Cloud Tencent is an one-stop microservice solution which implements the standard Spring Cloud SPI. It integrates
Spring Cloud with Tencent middlewares and makes it easy to develop microservice.

<img src="https://user-images.githubusercontent.com/4991116/170412596-692f8dae-42f7-495f-a451-01396e381eb0.png" width="80%" />

**Service discovery and governance**

Spring Cloud Tencent integrates Spring Cloud with Polaris which is an open source system for service discovery and
governance.

- [Polaris Github](https://github.com/polarismesh/polaris)

Spring Cloud with Polaris can solve these problem:

- service management: service discovery, service registry and health check
- traffic control: customizable routing, load balance, rate limiting and access control
- fault tolerance: circuit breaker for service, interface and instance
- config management: config version control, grayscale release and dynamic update

## How to build

Run these commands to build this project as follow.

**Linux and Mac**

```
./mvnw clean package
```

**Windows**

```
.\mvnw.cmd clean package
```

## How to use

All the components of Spring Cloud Tencent have been uploaded to the Maven central repository, just need to introduce
dependencies.

> Notice:
> The version list of Spring Cloud Tencent can be found
> in
> [Spring Cloud Tencent Version Management](https://github.com/Tencent/spring-cloud-tencent/wiki/Spring-Cloud-Tencent-%E7%89%88%E6%9C%AC%E7%AE%A1%E7%90%86)
> .

For example:

```` xml  
<!-- add spring-cloud-tencent bom  -->
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>com.tencent.cloud</groupId>
            <artifactId>spring-cloud-tencent-dependencies</artifactId>
            <version>${LATEST_VERSION_FROM_VERSION_MANAGEMENT_IN_WIKI}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>    
                 
<!-- add spring-cloud-starter-tencent-polaris-discovery dependency  -->
<dependencies>
    <dependency>
        <groupId>com.tencent.cloud</groupId>
        <artifactId>spring-cloud-starter-tencent-polaris-discovery</artifactId>
    </dependency>
</dependencies>

````

## Examples

The experience environment of Polaris is provided for developers:

- [Polaris Console](http://119.91.66.223:80)
- Polaris Server Address: `grpc://119.91.66.223:8091`

The address of Polaris server in spring-cloud-tencent-example is `grpc://119.91.66.223:8091` by default.

### Side Registry

With `spring-cloud-starter-tencent-polaris-discovery`, opt in to registering the same service instance with a separate Polaris cluster. The primary registry still uses `spring.cloud.polaris.address`; service discovery and configuration do not use the side registry.

```yaml
spring:
  cloud:
    polaris:
      ai-registry:
        enabled: true
        address: grpc://polaris-side.example.com:8091
```

- Registration runs asynchronously after primary registration succeeds. Comma-separated addresses are nodes of one side cluster, not separate registration targets. Do not use another endpoint of the primary cluster. Primary credentials and custom metadata are not forwarded.
- Transient registration failures are retried in the background with a delay capped at 60 seconds. After registration succeeds, the SDK handles heartbeats. Side registry outages do not affect primary registration, application startup, or readiness. Normal shutdown attempts to deregister the instance.
- The side registrar writes to `<spring.cloud.polaris.logging.path>/ai-registry/ai-registry.log`. If the base path is unset, it falls back to `polaris.log.home`, then `./polaris/logs`. SDK log locations do not change.

## Chat Group

Please scan the QR code to add WeChat, and send "Spring Cloud Tencent" to apply for joining the group.

<img src="https://github.com/Tencent/spring-cloud-tencent/assets/24446200/77912670-aa7b-44ec-a312-42a05d59b109" width=20% height=20%>

## Stargazers over time

If you are interested in Spring Cloud Tencent, please follow our project, thank you very much.

[![Stargazers over time](https://starchart.cc/Tencent/spring-cloud-tencent.svg)](https://starchart.cc/Tencent/spring-cloud-tencent)
