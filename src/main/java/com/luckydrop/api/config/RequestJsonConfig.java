package com.luckydrop.api.config;

import com.luckydrop.api.domain.content.dto.ManagerContentCreateRequest;
import com.luckydrop.api.domain.content.dto.ManagerContentUpdateRequest;
import com.luckydrop.api.domain.drawresult.dto.DrawResultDeliveryUpdateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationAccessRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeBatchCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeUpdateRequest;
import com.luckydrop.api.domain.message.dto.MessageResetRequest;
import com.luckydrop.api.domain.message.dto.MessageSubmitRequest;
import com.luckydrop.api.domain.reward.dto.RewardBatchCreateRequest;
import com.luckydrop.api.domain.reward.dto.RewardBatchUpdateRequest;
import com.luckydrop.api.domain.reward.dto.RewardUpdateRequest;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.AbstractJacksonHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.MapperBuilder;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;

import static tools.jackson.databind.cfg.CoercionAction.Fail;

@Configuration(proxyBeanMethods = false)
public class RequestJsonConfig implements WebMvcConfigurer {

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.configureMessageConverters(converter -> {
            if (converter instanceof AbstractJacksonHttpMessageConverter<?> jacksonConverter) {
                registerRequestMappers(jacksonConverter);
            }
        });
    }

    private <M extends ObjectMapper> void registerRequestMappers(AbstractJacksonHttpMessageConverter<M> converter) {
        MapperBuilder<M, ?> builder = converter.getMapper().rebuild();
        M strict = builder
                .withCoercionConfig(LogicalType.Textual, config -> config
                        .setCoercion(CoercionInputShape.Integer, Fail)
                        .setCoercion(CoercionInputShape.Float, Fail)
                        .setCoercion(CoercionInputShape.Boolean, Fail))
                .withCoercionConfig(LogicalType.Integer, config -> config
                        .setCoercion(CoercionInputShape.String, Fail)
                        .setCoercion(CoercionInputShape.EmptyString, Fail)
                        .setCoercion(CoercionInputShape.Float, Fail))
                .withCoercionConfig(LogicalType.Boolean, config -> config
                        .setCoercion(CoercionInputShape.String, Fail)
                        .setCoercion(CoercionInputShape.EmptyString, Fail)
                        .setCoercion(CoercionInputShape.Integer, Fail))
                .addModule(new SimpleModule().addDeserializer(OffsetDateTime.class, new OffsetTimestampDeserializer()))
                .build();

        // Apply strict scalar binding to these request bodies, including their batch items.
        for (Class<?> requestType : List.of(ManagerContentCreateRequest.class, ManagerContentUpdateRequest.class,
                InvitationAccessRequest.class, InvitationCodeCreateRequest.class, InvitationCodeBatchCreateRequest.class,
                InvitationCodeUpdateRequest.class, MessageSubmitRequest.class, MessageResetRequest.class,
                RewardUpdateRequest.class, RewardBatchCreateRequest.class, RewardBatchUpdateRequest.class,
                DrawResultDeliveryUpdateRequest.class)) {
            converter.registerMappersForType(requestType, mappers ->
                    converter.getSupportedMediaTypes().forEach(mediaType -> mappers.put(mediaType, strict)));
        }
    }

    private static class OffsetTimestampDeserializer extends ValueDeserializer<OffsetDateTime> {
        @Override
        public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) {
            // The built-in date/time reader also accepts epoch numbers and trims timestamp strings.
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                try {
                    return OffsetDateTime.parse(parser.getString());
                } catch (DateTimeParseException ignored) {
                    // Do not include the input in the error.
                }
            }
            return context.reportInputMismatch(OffsetDateTime.class, "Expected an ISO 8601 timestamp with an offset");
        }
    }
}
