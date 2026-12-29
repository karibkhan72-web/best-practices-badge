# frozen_string_literal: true

# Copyright 2026 The Linux Foundation and OpenSSF
# SPDX-License-Identifier: MIT

require 'test_helper'
require 'minitest/mock'

class AiAssistantServiceTest < ActiveSupport::TestCase
  class FakeHttp
    attr_accessor :use_ssl, :open_timeout, :read_timeout

    def initialize(response)
      @response = response
    end

    def request(_request)
      @response
    end
  end

  test 'uses Ollama chat response' do
    response = Net::HTTPOK.new('1.1', '200', 'OK')
    response.instance_variable_set(:@read, true)
    response.instance_variable_set(:@body, '{"message":{"content":"Local answer"}}')

    Net::HTTP.stub(:new, FakeHttp.new(response)) do
      answer = AiAssistantService.new(provider: 'ollama',
                                      model: 'llama3.2').chat(
                                        [{ role: 'user', content: 'Hello' }]
                                      )
      assert_equal 'Local answer', answer
    end
  end

  test 'uses OpenAI chat response' do
    response = Net::HTTPOK.new('1.1', '200', 'OK')
    response.instance_variable_set(:@read, true)
    response.instance_variable_set(
      :@body, '{"choices":[{"message":{"content":"Cloud answer"}}]}'
    )

    with_env('OPENAI_API_KEY' => 'test-key') do
      Net::HTTP.stub(:new, FakeHttp.new(response)) do
        answer = AiAssistantService.new(provider: 'openai',
                                        model: 'gpt-4o-mini').chat(
                                          [{ role: 'user', content: 'Hello' }]
                                        )
        assert_equal 'Cloud answer', answer
      end
    end
  end

  test 'rejects missing OpenAI key' do
    with_env('OPENAI_API_KEY' => nil) do
      error =
        assert_raises(StandardError) do
          AiAssistantService.new(provider: 'openai').chat(
            [{ role: 'user', content: 'Hello' }]
          )
        end
      assert_equal 'OPENAI_API_KEY is not configured', error.message
    end
  end

  private

  def with_env(values)
    saved = values.to_h { |name, _| [name, ENV.fetch(name, nil)] }
    values.each do |name, value|
      value.nil? ? ENV.delete(name) : ENV[name] = value
    end
    yield
  ensure
    saved.each do |name, value|
      value.nil? ? ENV.delete(name) : ENV[name] = value
    end
  end
end
