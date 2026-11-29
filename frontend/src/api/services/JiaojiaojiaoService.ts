/* generated using openapi-typescript-codegen -- do not edit */
/* istanbul ignore file */
/* tslint:disable */
/* eslint-disable */
import type { JiaojiaojiaoSmsCreateIn } from '../models/JiaojiaojiaoSmsCreateIn';
import type { JiaojiaojiaoSmsCreateOut } from '../models/JiaojiaojiaoSmsCreateOut';
import type { JiaojiaojiaoSmsLoginIn } from '../models/JiaojiaojiaoSmsLoginIn';
import type { JiaojiaojiaoSmsSendIn } from '../models/JiaojiaojiaoSmsSendIn';
import type { JiaojiaojiaoSmsSessionIn } from '../models/JiaojiaojiaoSmsSessionIn';
import type { OutBase } from '../models/OutBase';
import type { CancelablePromise } from '../core/CancelablePromise';
import { OpenAPI } from '../core/OpenAPI';
import { request as __request } from '../core/request';
export class JiaojiaojiaoService {
    /**
     * Create Sms
     * @param requestBody
     * @returns JiaojiaojiaoSmsCreateOut Successful Response
     * @throws ApiError
     */
    public static createJiaojiaojiaoSms(
        requestBody: JiaojiaojiaoSmsCreateIn,
    ): CancelablePromise<JiaojiaojiaoSmsCreateOut> {
        return __request(OpenAPI, {
            method: 'POST',
            url: '/api/login/jiaojiaojiao/sms/create',
            body: requestBody,
            mediaType: 'application/json',
            errors: {
                422: `Validation Error`,
            },
        });
    }
    /**
     * Send Sms
     * @param requestBody
     * @returns OutBase Successful Response
     * @throws ApiError
     */
    public static sendJiaojiaojiaoSms(
        requestBody: JiaojiaojiaoSmsSendIn,
    ): CancelablePromise<OutBase> {
        return __request(OpenAPI, {
            method: 'POST',
            url: '/api/login/jiaojiaojiao/sms/send',
            body: requestBody,
            mediaType: 'application/json',
            errors: {
                422: `Validation Error`,
            },
        });
    }
    /**
     * Login Sms
     * @param requestBody
     * @returns OutBase Successful Response
     * @throws ApiError
     */
    public static loginJiaojiaojiaoSms(
        requestBody: JiaojiaojiaoSmsLoginIn,
    ): CancelablePromise<OutBase> {
        return __request(OpenAPI, {
            method: 'POST',
            url: '/api/login/jiaojiaojiao/sms/login',
            body: requestBody,
            mediaType: 'application/json',
            errors: {
                422: `Validation Error`,
            },
        });
    }
    /**
     * Cancel Sms
     * @param requestBody
     * @returns OutBase Successful Response
     * @throws ApiError
     */
    public static cancelJiaojiaojiaoSms(
        requestBody: JiaojiaojiaoSmsSessionIn,
    ): CancelablePromise<OutBase> {
        return __request(OpenAPI, {
            method: 'POST',
            url: '/api/login/jiaojiaojiao/sms/cancel',
            body: requestBody,
            mediaType: 'application/json',
            errors: {
                422: `Validation Error`,
            },
        });
    }
}
