# frozen_string_literal: true

# Copyright 2026 The Linux Foundation and OpenSSF
# SPDX-License-Identifier: MIT

require 'test_helper'
require 'minitest/mock'

class AssistantControllerTest < ActionDispatch::IntegrationTest
  test 'redirects unauthenticated visitors to login' do
    get assistant_path(locale: :en)
    assert_redirected_to login_path(locale: :en)
  end

  test 'shows assistant to authenticated users' do
    log_in_as(users(:test_user))
    get assistant_path(locale: :en)
    assert_response :success
    assert_select '#assistant'
  end

  test 'rejects empty and invalid chat requests' do
    log_in_as(users(:test_user))
    post assistant_chat_path(locale: :en), params: { message: '', provider: 'ollama' },
                                             as: :json
    assert_response :unprocessable_entity

    post assistant_chat_path(locale: :en),
         params: { message: 'Hello', provider: 'invalid' },
         as: :json
    assert_response :unprocessable_entity

    post assistant_chat_path(locale: :en),
         params: { message: 'x' * 8_193, provider: 'ollama' },
         as: :json
    assert_response :unprocessable_entity
  end

  test 'sends chat with history to selected provider' do
    log_in_as(users(:test_user))
    assistant = Minitest::Mock.new
    assistant.expect(
      :chat,
      'Hello back!',
      [
        [
          { role: 'user', content: 'Earlier question' },
          { role: 'user', content: 'Hello' }
        ]
      ]
    )

    AiAssistantService.stub(:new, ->(**_options) { assistant }) do
      post assistant_chat_path(locale: :en),
           params: {
             message: 'Hello',
             provider: 'ollama',
             history: [{ role: 'user', content: 'Earlier question' }]
           },
           as: :json
    end

    assert_response :success
    assert_equal 'Hello back!', response.parsed_body['response']
    assistant.verify
  end
end
